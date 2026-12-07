package dev.likeazusa2.mekanismarmory.common.multiblock;

import mekanism.common.inventory.container.tile.MekanismTileContainer;
import mekanism.common.registration.impl.ContainerTypeRegistryObject;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

public final class ArmoryMultiblockMenu extends MekanismTileContainer<ArmoryMultiblockTile> {
    public ArmoryMultiblockMenu(ContainerTypeRegistryObject<?> type, int id, Inventory inv, ArmoryMultiblockTile tile) {
        super(type, id, inv, tile);
    }
    @Override protected int getInventoryYOffset() { return super.getInventoryYOffset() + 54; }
    @Override public boolean clickMenuButton(Player player, int button) {
        if (!canPlayerAccess(player) || !stillValid(player) || player.distanceToSqr(tile.getBlockPos().getCenter()) > 64) return false;
        if (button == 0) {
            if (!player.level().isClientSide) tile.getMultiblock().setEnabled(!tile.getMultiblock().enabled);
            return true;
        }
        return false;
    }
}
