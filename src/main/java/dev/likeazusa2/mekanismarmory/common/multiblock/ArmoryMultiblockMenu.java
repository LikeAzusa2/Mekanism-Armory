package dev.likeazusa2.mekanismarmory.common.multiblock;

import mekanism.common.inventory.container.tile.MekanismTileContainer;
import mekanism.common.registration.impl.ContainerTypeRegistryObject;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;

public final class ArmoryMultiblockMenu extends MekanismTileContainer<ArmoryMultiblockTile> {
    public static final int EXTRA_HEIGHT = 68;
    public static final int TOGGLE_POWER = 0;
    // ID 1 was used by the removed port mode button.
    public static final int TOGGLE_MUTE = 2;
    public static final int COOL_DOWN = 3;

    public ArmoryMultiblockMenu(ContainerTypeRegistryObject<?> type, int id, Inventory inv, ArmoryMultiblockTile tile) {
        super(type, id, inv, tile);
    }
    @Override protected int getInventoryYOffset() { return super.getInventoryYOffset() + EXTRA_HEIGHT; }
    @Override public boolean clickMenuButton(Player player, int button) {
        if (!canPlayerAccess(player) || !stillValid(player) || player.distanceToSqr(tile.getBlockPos().getCenter()) > 64) return false;
        var data = tile.getMultiblock();
        if (!data.isFormed()) return false;
        if (button == COOL_DOWN) {
            if (data.kind != MegastructureKind.CORONA || data.enabled || data.ignitionTicks == 0) return false;
            if (!player.level().isClientSide) data.coolDown();
            return true;
        }
        if (button != TOGGLE_POWER && button != TOGGLE_MUTE) return false;
        if (!player.level().isClientSide) {
            if (button == TOGGLE_POWER) data.setEnabled(!data.enabled);
            else data.setMuted(!data.muted);
        }
        return true;
    }
}
