package dev.likeazusa2.mekanismarmory.common.codex;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** The server never accepts progress, target positions or player identifiers from a client. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public record CodexPacket(String action, String node) implements CustomPacketPayload {
    private static final Type<CodexPacket> TYPE = new Type<>(MekanismArmory.id("codex_intent"));
    private static final StreamCodec<ByteBuf, CodexPacket> CODEC = StreamCodec.composite(
          ByteBufCodecs.stringUtf8(16), CodexPacket::action, ByteBufCodecs.stringUtf8(48), CodexPacket::node, CodexPacket::new);
    @Override public Type<CodexPacket> type() { return TYPE; }

    record Update(String action, String node, CompoundTag state) implements CustomPacketPayload {
        static final Type<Update> TYPE = new Type<>(MekanismArmory.id("codex_update"));
        static final StreamCodec<FriendlyByteBuf,Update> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeUtf(packet.action, 16);
            buf.writeUtf(packet.node, 48);
            buf.writeNbt(packet.state);
        }, buf -> new Update(buf.readUtf(16), buf.readUtf(48), java.util.Objects.requireNonNull(buf.readNbt())));
        @Override public Type<Update> type() { return TYPE; }
    }

    record Pose(int player, boolean open, boolean tap) implements CustomPacketPayload {
        static final Type<Pose> TYPE = new Type<>(MekanismArmory.id("codex_pose"));
        static final StreamCodec<ByteBuf,Pose> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Pose::player,
              ByteBufCodecs.BOOL, Pose::open, ByteBufCodecs.BOOL, Pose::tap, Pose::new);
        @Override public Type<Pose> type() { return TYPE; }
    }

    @SubscribeEvent public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, (msg, ctx) -> CodexEvents.intent((ServerPlayer) ctx.player(), msg))
              .playToClient(Update.TYPE, Update.CODEC, (msg, ctx) -> Client.receive(msg))
              .playToClient(Pose.TYPE, Pose.CODEC, (msg, ctx) -> Client.pose(msg));
    }

    private static final class Client {
        static void receive(Update msg) {
            dev.likeazusa2.mekanismarmory.client.codex.CodexScreen.receive(msg.action, msg.node, msg.state);
        }
        static void pose(Pose msg) {
            dev.likeazusa2.mekanismarmory.client.codex.CodexHands.remote(msg.player, msg.open, msg.tap);
        }
    }

    public static void send(String action, String node) {
        PacketDistributor.sendToServer(new CodexPacket(action, node));
    }
}
