package dev.likeazusa2.mekanismarmory.common.machine;

import mekanism.common.inventory.container.tile.MekanismTileContainer;
import mekanism.common.registration.impl.ContainerTypeRegistryObject;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

public final class ArmoryIndustryMenu extends MekanismTileContainer<ArmoryIndustryTile> {
    public ArmoryIndustryMenu(ContainerTypeRegistryObject<?> type, int id, Inventory inventory, ArmoryIndustryTile tile) {
        super(type, id, inventory, tile);
    }

    @Override
    protected int getInventoryYOffset() {
        return super.getInventoryYOffset() + 78;
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if (!canPlayerAccess(player) || !stillValid(player) || player.distanceToSqr(tile.getBlockPos().getCenter()) > 64
              || (button != 0 && button != 1)) {
            return false;
        }
        if (!player.level().isClientSide) {
            tile.cycleProgram(button == 0 ? -1 : 1);
        }
        return true;
    }
}
