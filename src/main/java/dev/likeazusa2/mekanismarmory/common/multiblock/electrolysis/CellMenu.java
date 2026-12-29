package dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis;

import mekanism.api.chemical.ChemicalStack;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingMenu;
import mekanism.common.inventory.container.sync.SyncableFluidStack;
import mekanism.common.inventory.container.sync.chemical.SyncableChemicalStack;
import mekanism.common.tile.TileEntityChemicalTank.GasMode;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

public final class CellMenu extends ProcessingMenu<Cell> {
    @Override public int tankCapacity() { return Cell.tankCapacity(length()); }

    public static final int EXTRA_HEIGHT = 56;
    private final int[] data = new int[12];
    private final ChemicalStack[] products = {ChemicalStack.EMPTY, ChemicalStack.EMPTY};
    private FluidStack feed = FluidStack.EMPTY;
    private static final GasMode[] MODES = GasMode.values();

    public CellMenu(int id, Inventory inventory, @Nullable Cell cell) {
        super(Electrolysis.MENU, id, inventory, cell);
        addSlotsAndOpen();
        trackArray(data);
        track(SyncableFluidStack.create(() -> feed, stack -> feed = stack));
        for (int i = 0; i < 2; i++) {
            int slot = i;
            track(SyncableChemicalStack.create(() -> products[slot], stack -> products[slot] = stack));
        }
        update();
    }

    private void update() {
        if (controller == null) return;
        feed = controller.input;
        data[0] = controller.length;
        data[1] = controller.amount;
        data[2] = controller.energy;
        data[3] = controller.status;
        data[4] = controller.rate;
        data[5] = controller.paused ? 1 : 0;
        data[6] = controller.choiceCount();
        data[7] = controller.selectedIndex();
        for (int i = 0; i < 2; i++) {
            data[8+i] = controller.stored[i];
            data[10+i] = controller.modes[i].ordinal();
            products[i] = controller.product(i);
        }
    }

    public int length() { return data[0]; }
    public int amount() { return data[1]; }
    public int energy() { return data[2]; }
    public int status() { return data[3]; }
    public int rate() { return data[4]; }
    public boolean paused() { return data[5] != 0; }
    public boolean canChoose() { return data[6] > 1 || data[6] == 1 && data[7] < 0; }
    public int selectedIndex() { return data[7]; }
    public int stored(int i) { return data[8+i]; }
    public GasMode mode(int i) { return MODES[data[10+i]]; }
    public FluidStack input() { return feed; }
    public ChemicalStack product(int i) { return products[i]; }

    @Override protected int getInventoryYOffset() { return super.getInventoryYOffset() + EXTRA_HEIGHT; }
    @Override public void broadcastChanges() { update(); super.broadcastChanges(); }

    public boolean select(Player player, ResourceLocation id) {
        if (!editable(player) || !controller.select(id)) return false;
        broadcastChanges();
        return true;
    }

    @Override protected boolean handleControl(int id) {
        if (id < 0 || id > 2) return false;
        if (id == 2) controller.paused = !controller.paused;
        else controller.modes[id] = MODES[(controller.modes[id].ordinal() + 1) % MODES.length];
        controller.setChanged();
        return true;
    }
}
