package dev.likeazusa2.mekanismarmory.common.multiblock.rotary;

import mekanism.api.chemical.ChemicalStack;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingMenu;
import mekanism.common.inventory.container.sync.SyncableFluidStack;
import mekanism.common.inventory.container.sync.chemical.SyncableChemicalStack;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import net.neoforged.neoforge.fluids.FluidStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

public final class RotorMenu extends ProcessingMenu<Rotor> {
    @Override public int tankCapacity() { return Rotor.tankCapacity(rings()); }

    public static final int EXTRA_HEIGHT = 56;
    private final int[] data = new int[12];
    private Product fluid = Product.EMPTY, gas = Product.EMPTY;

    public RotorMenu(int id, Inventory inventory, @Nullable Rotor rotor) {
        super(PhaseRotary.MENU, id, inventory, rotor);
        addSlotsAndOpen();
        trackArray(data);
        track(SyncableFluidStack.create(() -> fluid.fluid(), stack -> fluid = Product.of(stack)));
        track(SyncableChemicalStack.create(() -> gas.chemical(), stack -> gas = Product.of(stack)));
        update();
    }

    private void update() {
        if (controller == null) return;
        fluid = controller.contents[0];
        gas = controller.contents[1];
        data[0] = controller.rings;
        data[1] = controller.strong();
        data[2] = controller.energy;
        data[3] = controller.status;
        data[4] = controller.rate;
        data[5] = controller.paused ? 1 : 0;
        data[6] = controller.choiceCount();
        data[7] = controller.selection;
        data[8] = controller.stored[0];
        data[9] = controller.stored[1];
        data[10] = controller.feed;
        data[11] = controller.capacity();
    }

    public int rings() { return data[0]; }
    public int strong() { return data[1]; }
    public int capacity() { return data[11]; }
    public boolean condensing() { return data[10] == 1; }
    public Product input() { return condensing() ? gas : fluid; }
    public Product output() { return condensing() ? fluid : gas; }
    public int outputAmount() { return stored(condensing() ? 0 : 1); }
    public FluidStack fluid() { return fluid.fluid(); }
    public ChemicalStack gas() { return gas.chemical(); }
    public int energy() { return data[2]; }
    public int status() { return data[3]; }
    public int rate() { return data[4]; }
    public boolean paused() { return data[5] != 0; }
    public boolean canChoose() { return data[6] > 1 || data[6] == 1 && data[7] < 0; }
    public int selectedIndex() { return data[7]; }
    public int stored(int i) { return data[8+i]; }
    @Override protected int getInventoryYOffset() { return super.getInventoryYOffset() + EXTRA_HEIGHT; }
    @Override public void broadcastChanges() { update(); super.broadcastChanges(); }

    public boolean select(Player player, ResourceLocation id) {
        if (!editable(player) || !controller.select(id)) return false;
        broadcastChanges();
        return true;
    }

    @Override protected boolean handleControl(int id) {
        if (id < 0 || id > 1) return false;
        controller.control(id);
        return true;
    }
}
