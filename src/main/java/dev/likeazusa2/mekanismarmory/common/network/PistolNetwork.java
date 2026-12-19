package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolActions;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolScan;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class PistolNetwork {
    private PistolNetwork() {
    }

    public enum Key { FIRE, RELOAD, CANCEL, FIRE_MARKED }

    public record Intent(Key key, int selected, int spare, long sequence) implements CustomPacketPayload {
        public static final Type<Intent> TYPE = new Type<>(MekanismArmory.id("pistol_intent"));
        public static final StreamCodec<FriendlyByteBuf, Intent> STREAM_CODEC = StreamCodec.of((buf, p) -> {
            buf.writeEnum(p.key);
            buf.writeByte(p.selected);
            buf.writeByte(p.spare);
            buf.writeVarLong(p.sequence);
        }, buf -> new Intent(buf.readEnum(Key.class), buf.readUnsignedByte(), buf.readByte(), buf.readVarLong()));

        public Intent {
            if (key == null || selected < 0 || selected >= 9 || sequence < 0 || spare < -1
                  || spare >= 36 && spare != Inventory.SLOT_OFFHAND || key != Key.RELOAD && spare != -1) {
                throw new IllegalArgumentException("Invalid SP01 intent");
            }
        }

        @Override public Type<Intent> type() { return TYPE; }
    }

    /** Only private snapshots contain marks. Disconnected slots have no target identity. */
    public record Mark(int slot, int entityId, int ticks) {
        public Mark {
            if (slot < 0 || slot >= PistolScan.MAX_SLOTS || entityId < 0 || ticks < PistolScan.LOST || ticks > PistolScan.LOCK_TICKS
                  || ticks == PistolScan.LOST && entityId != 0) throw new IllegalArgumentException("Invalid SP01 mark");
        }
    }

    public static final int DIRECT_SHOT = PistolScan.MAX_SLOTS + 1;

    /** 0 means no shot, 1..MAX_SLOTS identify the confirmed mark and DIRECT_SHOT is unmarked. */
    public record State(int playerId, int selected, long sequence, long time, boolean scanning, int lights, int shot,
                        LoadingKind loading, int elapsed, int duration, int planned, List<Mark> marks) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(MekanismArmory.id("pistol_state"));
        public static final StreamCodec<FriendlyByteBuf, State> STREAM_CODEC = StreamCodec.of(State::write, State::read);

        public State {
            marks = List.copyOf(marks);
            if (playerId < 0 || selected < 0 || selected >= 9 || sequence < 0 || time < 0 || lights < 0 || lights > PistolScan.SLOT_MASK
                  || shot < 0 || shot > DIRECT_SHOT || loading == null || elapsed < 0 || elapsed > duration || duration > 50
                  || planned < 0 || planned > PistolState.CAPACITY || (duration == 0) != (loading == LoadingKind.NONE)
                  || marks.size() > PistolScan.MAX_SLOTS || !scanning && (!marks.isEmpty() || lights != 0)
                  || loading != LoadingKind.NONE && scanning) throw new IllegalArgumentException("Invalid SP01 state");
            int slots = 0;
            for (Mark mark : marks) {
                if ((slots & 1 << mark.slot) != 0) throw new IllegalArgumentException("Duplicate SP01 slot");
                slots |= 1 << mark.slot;
            }
        }

        public State appearance() {
            return new State(playerId, selected, sequence, time, scanning, lights, shot, loading, elapsed, duration, planned, List.of());
        }

        @Override public Type<State> type() { return TYPE; }

        private static void write(FriendlyByteBuf buf, State state) {
            buf.writeVarInt(state.playerId);
            buf.writeByte(state.selected);
            buf.writeVarLong(state.sequence);
            buf.writeVarLong(state.time);
            buf.writeBoolean(state.scanning);
            buf.writeByte(state.lights);
            buf.writeByte(state.shot);
            buf.writeEnum(state.loading);
            buf.writeByte(state.elapsed);
            buf.writeByte(state.duration);
            buf.writeByte(state.planned);
            buf.writeByte(state.marks.size());
            for (Mark mark : state.marks) {
                buf.writeByte(mark.slot);
                buf.writeVarInt(mark.entityId);
                buf.writeByte(mark.ticks);
            }
        }

        private static State read(FriendlyByteBuf buf) {
            int player = buf.readVarInt(), selected = buf.readUnsignedByte();
            long id = buf.readVarLong(), time = buf.readVarLong();
            boolean scan = buf.readBoolean();
            int lights = buf.readUnsignedByte(), shot = buf.readUnsignedByte();
            LoadingKind loading = buf.readEnum(LoadingKind.class);
            int elapsed = buf.readUnsignedByte(), duration = buf.readUnsignedByte(), planned = buf.readUnsignedByte();
            int size = buf.readUnsignedByte();
            if (size > PistolScan.MAX_SLOTS) throw new IllegalArgumentException("Too many SP01 slots");
            List<Mark> marks = new ArrayList<>(size);
            for (int i = 0; i < size; i++) marks.add(new Mark(buf.readUnsignedByte(), buf.readVarInt(), buf.readByte()));
            return new State(player, selected, id, time, scan, lights, shot, loading, elapsed, duration, planned, marks);
        }
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("6")
              .playToServer(Intent.TYPE, Intent.STREAM_CODEC, (intent, ctx) -> ctx.enqueueWork(() -> {
                  if (ctx.player() instanceof ServerPlayer player) PistolActions.input(player, intent);
              }))
              .playToClient(State.TYPE, State.STREAM_CODEC, (state, ctx) -> ctx.enqueueWork(() -> {
                  if (FMLEnvironment.dist.isClient()) ClientDispatch.receive(state);
              }));
    }

    public static void send(ServerPlayer player, State state, boolean observers) {
        PacketDistributor.sendToPlayer(player, state);
        if (observers) PacketDistributor.sendToPlayersTrackingEntity(player, state.appearance());
    }

    private static final class ClientDispatch {
        private static void receive(State state) {
            dev.likeazusa2.mekanismarmory.client.pistol.PistolClient.receive(state);
        }
    }
}
