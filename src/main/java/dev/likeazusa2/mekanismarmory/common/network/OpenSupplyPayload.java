package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.weapon.FieldSupplyMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public record OpenSupplyPayload(int selectedSlot) implements CustomPacketPayload {
    public static final Type<OpenSupplyPayload> TYPE = new Type<>(MekanismArmory.id("open_supply"));
    public static final StreamCodec<FriendlyByteBuf, OpenSupplyPayload> STREAM_CODEC = StreamCodec.of(
          (buf, request) -> buf.writeVarInt(request.selectedSlot), buf -> new OpenSupplyPayload(buf.readVarInt()));

    @Override public Type<OpenSupplyPayload> type() {
        return TYPE;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, STREAM_CODEC, (request, context) -> {
            if (context.player() instanceof ServerPlayer player) FieldSupplyMenu.open(player, request.selectedSlot);
        });
    }
}
