package dev.likeazusa2.mekanismarmory.common.multiblock.distillation;

import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.energy.IStrictEnergyHandler;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** One endpoint per physical port. Retained handlers must stop working on disassembly or mode change. */
final class TowerPort implements IFluidHandler, IChemicalHandler, IStrictEnergyHandler {
    private final Tower tower;
    private final BlockPos pos;
    final int mode;
    private final boolean gas;

    TowerPort(Tower tower, BlockPos pos, int mode) {
        this.tower = tower;
        this.pos = pos;
        this.mode = mode;
        gas = mode >= 2 && tower.products[mode - 2].gas();
    }

    private boolean live() {
        if (!tower.bound(pos, this)) return false;
        var state = tower.getLevel().getBlockState(pos);
        return state.is(Distillation.PORT.get()) && state.getValue(Distillation.MODE) == mode && state.getValue(Distillation.GAS) == gas;
    }

    @Override public int getTanks() { return mode >= 1 && !gas ? 1 : 0; }
    @Override public int getTankCapacity(int tank) { return tank != 0 ? 0 : tower.tankCapacity(); }
    @Override public FluidStack getFluidInTank(int tank) {
        if (tank != 0 || getTanks() == 0 || !live()) return FluidStack.EMPTY;
        return mode == 1 ? tower.input.copyWithAmount(tower.amount)
              : tower.products[mode - 2].fluid().copyWithAmount(tower.stored[mode - 2]);
    }

    @Override public boolean isFluidValid(int tank, FluidStack stack) {
        return tank == 0 && mode == 1 && live() && tower.accepts(stack);
    }
    @Override public int fill(FluidStack stack, FluidAction action) {
        if (mode != 1 || !live()) return 0;
        if (!tower.accepts(stack)) return 0;
        int accepted = Math.min(Math.max(0, tower.tankCapacity() - tower.amount), stack.getAmount());
        if (action.execute() && accepted > 0) {
            tower.setInput(stack);
            tower.amount += accepted;
            tower.setChanged();
        }
        return accepted;
    }
    @Override public FluidStack drain(FluidStack stack, FluidAction action) {
        if (stack.isEmpty() || !FluidStack.isSameFluidSameComponents(stack, getFluidInTank(0))) return FluidStack.EMPTY;
        return drain(stack.getAmount(), action);
    }
    @Override public FluidStack drain(int amount, FluidAction action) {
        if (amount <= 0 || getTanks() == 0 || !live()) return FluidStack.EMPTY;
        // Allow a paused tower to return leftover feed, including sub-recipe amounts.
        if (mode == 1) {
            if (tower.enabled != 0 || tower.amount == 0) return FluidStack.EMPTY;
            int returned = Math.min(amount, tower.amount);
            if (action.execute()) {
                tower.amount -= returned;
                tower.setChanged();
            }
            return tower.input.copyWithAmount(returned);
        }
        int drained = Math.min(amount, tower.stored[mode - 2]);
        if (drained == 0) return FluidStack.EMPTY;
        if (action.execute()) {
            tower.stored[mode - 2] -= drained;
            tower.setChanged();
        }
        return tower.products[mode - 2].fluid().copyWithAmount(drained);
    }

    @Override public int getChemicalTanks() { return gas ? 1 : 0; }
    @Override public long getChemicalTankCapacity(int tank) { return tank == 0 && gas ? tower.tankCapacity() : 0; }
    @Override public boolean isValid(int tank, ChemicalStack stack) { return false; }
    @Override public ChemicalStack getChemicalInTank(int tank) {
        return tank == 0 && gas && live() ? tower.products[mode - 2].chemical().copyWithAmount(tower.stored[mode - 2]) : ChemicalStack.EMPTY;
    }
    @Override public void setChemicalInTank(int tank, ChemicalStack stack) { }
    @Override public ChemicalStack insertChemical(int tank, ChemicalStack stack, Action action) { return stack; }
    @Override public ChemicalStack extractChemical(int tank, long amount, Action action) {
        if (tank != 0 || !gas || amount <= 0 || !live()) return ChemicalStack.EMPTY;
        int drained = (int) Math.min(amount, tower.stored[mode - 2]);
        if (drained == 0) return ChemicalStack.EMPTY;
        if (action.execute()) {
            tower.stored[mode - 2] -= drained;
            tower.setChanged();
        }
        return tower.products[mode - 2].chemical().copyWithAmount(drained);
    }

    @Override public int getEnergyContainerCount() { return mode == 0 ? 1 : 0; }
    @Override public long getEnergy(int i) { return i == 0 && mode == 0 && live() ? tower.energy : 0; }
    @Override public void setEnergy(int i, long energy) { }
    @Override public long getMaxEnergy(int i) { return i == 0 && mode == 0 ? tower.energyCapacity() : 0; }
    @Override public long getNeededEnergy(int i) { return Math.max(0, getMaxEnergy(i) - getEnergy(i)); }
    @Override public long insertEnergy(int i, long energy, Action action) {
        if (i != 0 || mode != 0 || energy <= 0 || !live()) return energy;
        int accepted = (int) Math.min(getNeededEnergy(i), energy);
        if (action.execute() && accepted > 0) {
            tower.energy += accepted;
            tower.setChanged();
        }
        return energy - accepted;
    }
    @Override public long extractEnergy(int i, long amount, Action action) { return 0; }
}
