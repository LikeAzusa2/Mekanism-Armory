package dev.likeazusa2.mekanismarmory.common.machine;

import dev.likeazusa2.mekanismarmory.common.machine.IndustrySupply.Result;
import dev.likeazusa2.mekanismarmory.common.network.IndustryProgramPayload;
import dev.likeazusa2.mekanismarmory.common.network.IndustryProgramPayload.Action;
import mekanism.common.inventory.container.tile.MekanismTileContainer;
import mekanism.common.registration.impl.ContainerTypeRegistryObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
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

    private boolean accessible(Player player) {
        return player == inv.player && player.containerMenu == this && player.level() == tile.getLevel()
              && player.isAlive() && !player.isSpectator() && stillValid(player)
              && player.distanceToSqr(tile.getBlockPos().getCenter()) <= 64 && canPlayerAccess(player);
    }

    public Result previewSupply(ResourceLocation id) {
        return supply(id, false, false);
    }

    private Result supply(ResourceLocation id, boolean bulk, boolean execute) {
        if (!getCarried().isEmpty() || tile.progress() > 0 && !tile.program().equals(id)) return Result.BUSY;
        var recipe = tile.recipe(id);
        if (recipe == null) return Result.CHANGED;
        if (!execute && inv.player.isSpectator()) return Result.BUSY;
        return new IndustrySupply(this, inv.player, recipe).supply(bulk, execute);
    }

    public Result apply(ServerPlayer player, IndustryProgramPayload request) {
        if (request.menuId() != containerId || !accessible(player) || !tile.program().equals(request.expected())
              || !tile.hasProgram(request.target())) return Result.CHANGED;
        boolean changing = !tile.program().equals(request.target());
        if (changing && tile.progress() > 0 && request.action() != Action.CONFIRM) return Result.BUSY;
        if (request.action() == Action.SUPPLY || request.action() == Action.BULK) {
            Result result = supply(request.target(), request.action() == Action.BULK, true);
            if (result != Result.READY) return result;
        }
        if (changing) tile.selectProgram(request.target());
        broadcastChanges();
        return Result.READY;
    }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if ((button != 0 && button != 1) || !accessible(player) || tile.progress() > 0) return false;
        if (!player.level().isClientSide) tile.cycleProgram(button == 0 ? -1 : 1);
        return true;
    }
}
