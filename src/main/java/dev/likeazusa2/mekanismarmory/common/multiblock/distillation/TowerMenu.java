package dev.likeazusa2.mekanismarmory.common.multiblock.distillation;

import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import java.util.Arrays;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingMenu;
import mekanism.common.inventory.container.sync.SyncableFluidStack;
import mekanism.common.inventory.container.sync.chemical.SyncableChemicalStack;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

public final class TowerMenu extends ProcessingMenu<Tower> {
    @Override public int tankCapacity() { return Tower.tankCapacity(value(0)); }

    public static final int EXTRA_HEIGHT = 61;
    private final int[] data = new int[6 + Tower.SLOTS];
    private final Product[] products = new Product[Tower.SLOTS];
    private FluidStack feed = FluidStack.EMPTY;

    public TowerMenu(int id, Inventory inventory, @Nullable Tower tower) {
        super(Distillation.MENU, id, inventory, tower);
        Arrays.fill(products, Product.EMPTY);
        addSlotsAndOpen();
        trackArray(data);
        track(SyncableFluidStack.create(() -> feed, stack -> feed = stack));
        for (int i = 0; i < Tower.SLOTS; i++) {
            int slot = i;
            track(SyncableFluidStack.create(() -> products[slot].fluid(), stack ->
                  products[slot] = new Product(stack, products[slot].chemical())));
            track(SyncableChemicalStack.create(() -> products[slot].chemical(), stack ->
                  products[slot] = new Product(products[slot].fluid(), stack)));
        }
        update();
    }

    @Override protected int getInventoryYOffset() { return super.getInventoryYOffset() + EXTRA_HEIGHT; }

    private void update() {
        if (controller == null) return;
        data[0] = controller.layers;
        data[1] = controller.enabled;
        data[2] = controller.active;
        feed = controller.input;
        data[3] = 0;
        data[4] = controller.amount;
        data[5] = controller.energy;
        for (int i = 0; i < Tower.SLOTS; i++) {
            data[6 + i] = controller.stored[i];
            products[i] = controller.products[i];
            var route = controller.plans[i];
            if (route == null) data[3] |= 1 << i;
            else if (controller.tankCapacity() - controller.stored[i] < route.output()) data[3] |= 1 << (i + Tower.SLOTS);
        }
    }
    public Product product(int slot) { return products[slot]; }
    public FluidStack input() { return feed; }
    public boolean select(Player player, int slot, Product target) {
        if (!editable(player) || !controller.select(slot, target)) return false;
        broadcastChanges();
        return true;
    }
    public int value(int i) { return data[i]; }
    @Override public void broadcastChanges() { update(); super.broadcastChanges(); }
    @Override protected boolean handleControl(int id) {
        if (id < 0 || id >= Tower.SLOTS || controller.products[id].empty()) return false;
        controller.enabled ^= 1 << id;
        controller.setChanged();
        return true;
    }
}
