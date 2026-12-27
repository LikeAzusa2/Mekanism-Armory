package dev.likeazusa2.mekanismarmory.common.multiblock.distillation;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** An empty target clears the slot. Only the server's current recipe output can become a new template. */
public record TowerSelection(int menuId, int slot, Product target) implements CustomPacketPayload {
    private static final Type<TowerSelection> TYPE = new Type<>(MekanismArmory.id("tower_selection"));
    private static final StreamCodec<RegistryFriendlyByteBuf, TowerSelection> CODEC = StreamCodec.of((buf, selection) -> {
        buf.writeVarInt(selection.menuId);
        buf.writeByte(selection.slot);
        buf.writeBoolean(selection.target.gas());
        if (selection.target.gas()) ChemicalStack.STREAM_CODEC.encode(buf, selection.target.chemical());
        else FluidStack.OPTIONAL_STREAM_CODEC.encode(buf, selection.target.fluid());
    }, buf -> new TowerSelection(buf.readVarInt(), buf.readUnsignedByte(), buf.readBoolean()
          ? Product.of(ChemicalStack.STREAM_CODEC.decode(buf)) : Product.of(FluidStack.OPTIONAL_STREAM_CODEC.decode(buf))));

    @Override public Type<TowerSelection> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, (packet, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof TowerMenu menu
                  && menu.containerId == packet.menuId) menu.select(player, packet.slot, packet.target);
        });
    }
}
