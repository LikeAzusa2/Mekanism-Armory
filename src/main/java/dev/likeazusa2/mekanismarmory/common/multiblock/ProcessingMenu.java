package dev.likeazusa2.mekanismarmory.common.multiblock;

import mekanism.common.inventory.container.MekanismContainer;
import mekanism.common.inventory.container.sync.SyncableBoolean;
import mekanism.common.registration.impl.ContainerTypeRegistryObject;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

public abstract class ProcessingMenu<T extends ProcessingController> extends MekanismContainer {
    // Keep the low IDs available for outlet and process controls.
    public static final int TOGGLE_MUTE = 16;
    protected final @Nullable T controller;
    private boolean clientMuted;
    private @Nullable BlockPos access;

    public final ProcessingMenu<T> fromCasing(BlockPos pos) {
        access = pos.immutable();
        return this;
    }

    protected ProcessingMenu(ContainerTypeRegistryObject<?> type, int id, Inventory inventory, @Nullable T controller) {
        super(type, id, inventory);
        this.controller = controller;
        track(SyncableBoolean.create(this::muted, value -> clientMuted = value));
    }

    public abstract int tankCapacity();

    public final int energyCapacity() {
        return ProcessingController.POWER + tankCapacity();
    }

    public final boolean muted() { return controller == null ? clientMuted : controller.muted(); }

    @Override public final boolean stillValid(Player player) {
        return controller == null || !controller.isRemoved() && player.level() == controller.getLevel()
              && (access == null ? player.distanceToSqr(controller.getBlockPos().getCenter()) <= 64
              : player.distanceToSqr(access.getCenter()) <= 64 && controller.covers(access)
              && player.level().getBlockState(access).getBlock() instanceof ProcessingCasing);
    }

    @Override public final boolean canPlayerAccess(Player player) { return player == inv.player && stillValid(player); }

    protected final boolean editable(Player player) {
        return controller != null && !player.level().isClientSide && canPlayerAccess(player) && !player.isSpectator() && player.mayBuild();
    }

    @Override public final boolean clickMenuButton(Player player, int id) {
        if (!editable(player)) return false;
        if (id == TOGGLE_MUTE) controller.toggleMute();
        else if (!handleControl(id)) return false;
        broadcastChanges();
        return true;
    }

    protected abstract boolean handleControl(int id);
}
