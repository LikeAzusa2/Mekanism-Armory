package dev.likeazusa2.mekanismarmory.common.multiblock.rotary;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public record RotorSelection(int menuId, net.minecraft.resources.ResourceLocation recipe) implements CustomPacketPayload {
    private static final Type<RotorSelection> TYPE = new Type<>(MekanismArmory.id("rotor_selection"));
    private static final StreamCodec<RegistryFriendlyByteBuf, RotorSelection> CODEC = StreamCodec.of((buf, selection) -> {
        buf.writeVarInt(selection.menuId);
        buf.writeResourceLocation(selection.recipe);
    }, buf -> new RotorSelection(buf.readVarInt(), buf.readResourceLocation()));

    @Override public Type<RotorSelection> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, (packet, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof RotorMenu menu
                  && menu.containerId == packet.menuId) menu.select(player, packet.recipe);
        });
    }
}
