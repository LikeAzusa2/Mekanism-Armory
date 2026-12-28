package dev.likeazusa2.mekanismarmory.common.horizon;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public record HorizonPacket(String action, int value, int extra, BlockPos pos) implements CustomPacketPayload {
    private static final Type<HorizonPacket> TYPE = new Type<>(MekanismArmory.id("horizon"));
    private static final StreamCodec<ByteBuf, HorizonPacket> CODEC = StreamCodec.composite(
          ByteBufCodecs.stringUtf8(16), HorizonPacket::action, ByteBufCodecs.VAR_INT, HorizonPacket::value,
          ByteBufCodecs.VAR_INT, HorizonPacket::extra, BlockPos.STREAM_CODEC, HorizonPacket::pos, HorizonPacket::new);

    @Override public Type<HorizonPacket> type() { return TYPE; }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playBidirectional(TYPE, CODEC, (msg, ctx) -> {
            if (ctx.flow().isServerbound()) {
                HorizonTransit.request((ServerPlayer) ctx.player(), msg.action(), msg.pos());
            } else {
                Client.receive(msg);
            }
        });
    }

    private static class Client {
        static void receive(HorizonPacket msg) {
            dev.likeazusa2.mekanismarmory.client.horizon.HorizonClient.receive(msg);
        }
    }

    public static void send(String action, BlockPos pos) {
        PacketDistributor.sendToServer(new HorizonPacket(action, 0, 0, pos));
    }

    void to(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, this);
    }
}
