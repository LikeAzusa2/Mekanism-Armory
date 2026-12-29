package dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis;

import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.energy.IStrictEnergyHandler;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** One endpoint per physical port. Retained handlers must stop working on disassembly or mode change. */
final class CellPort implements IFluidHandler, IChemicalHandler, IStrictEnergyHandler {
    private final Cell cell;
    private final BlockPos pos;
    final int mode;
    private final boolean gas;

    CellPort(Cell cell, BlockPos pos, int mode) {
        this.cell = cell;
        this.pos = pos;
        this.mode = mode;
        gas = mode >= 2;
    }

    private boolean live() {
        if (!cell.bound(pos, this)) return false;
        var state = cell.getLevel().getBlockState(pos);
        return state.is(Electrolysis.PORT.get()) && state.getValue(Electrolysis.MODE) == mode;
    }

    @Override public int getTanks() { return mode >= 1 && !gas ? 1 : 0; }
    @Override public int getTankCapacity(int tank) { return tank == 0 && mode == 1 ? cell.tankCapacity() : 0; }
    @Override public FluidStack getFluidInTank(int tank) {
        if (tank != 0 || getTanks() == 0 || !live()) return FluidStack.EMPTY;
        return cell.input.copyWithAmount(cell.amount);
    }

    @Override public boolean isFluidValid(int tank, FluidStack stack) {
        return tank == 0 && mode == 1 && live() && cell.accepts(stack);
    }
    @Override public int fill(FluidStack stack, FluidAction action) {
        if (mode != 1 || !live()) return 0;
        if (!cell.accepts(stack)) return 0;
        int accepted = Math.min(Math.max(0, cell.tankCapacity() - cell.amount), stack.getAmount());
        if (action.execute() && accepted > 0) {
            cell.setInput(stack);
            cell.amount += accepted;
            cell.filled(pos);
            cell.setChanged();
        }
        return accepted;
    }
    @Override public FluidStack drain(FluidStack stack, FluidAction action) {
        if (stack.isEmpty() || !FluidStack.isSameFluidSameComponents(stack, getFluidInTank(0))) return FluidStack.EMPTY;
        return drain(stack.getAmount(), action);
    }
    @Override public FluidStack drain(int amount, FluidAction action) {
        if (amount <= 0 || getTanks() == 0 || !live()) return FluidStack.EMPTY;
        if (!cell.paused || cell.amount == 0) return FluidStack.EMPTY;
        int returned = Math.min(amount, cell.amount);
        if (action.execute()) {
            cell.amount -= returned;
            cell.setChanged();
        }
        return cell.input.copyWithAmount(returned);
    }

    @Override public int getChemicalTanks() { return gas ? 1 : 0; }
    @Override public long getChemicalTankCapacity(int tank) { return tank == 0 && gas ? cell.tankCapacity() : 0; }
    @Override public boolean isValid(int tank, ChemicalStack stack) { return false; }
    @Override public ChemicalStack getChemicalInTank(int tank) {
        return tank == 0 && gas && live() ? cell.products[mode - 2].copyWithAmount(cell.stored[mode - 2]) : ChemicalStack.EMPTY;
    }
    @Override public void setChemicalInTank(int tank, ChemicalStack stack) { }
    @Override public ChemicalStack insertChemical(int tank, ChemicalStack stack, Action action) { return stack; }
    @Override public ChemicalStack extractChemical(int tank, long amount, Action action) {
        if (tank != 0 || !gas || amount <= 0 || !live()) return ChemicalStack.EMPTY;
        int drained = (int) Math.min(amount, cell.stored[mode - 2]);
        if (drained == 0) return ChemicalStack.EMPTY;
        if (action.execute()) {
            cell.stored[mode - 2] -= drained;
            cell.setChanged();
        }
        return cell.products[mode - 2].copyWithAmount(drained);
    }

    @Override public int getEnergyContainerCount() { return mode == 0 ? 1 : 0; }
    @Override public long getEnergy(int i) { return i == 0 && mode == 0 && live() ? cell.energy : 0; }
    @Override public void setEnergy(int i, long energy) { }
    @Override public long getMaxEnergy(int i) { return i == 0 && mode == 0 ? cell.energyCapacity() : 0; }
    @Override public long getNeededEnergy(int i) { return Math.max(0, getMaxEnergy(i) - getEnergy(i)); }
    @Override public long insertEnergy(int i, long energy, Action action) {
        if (i != 0 || mode != 0 || energy <= 0 || !live()) return energy;
        int accepted = (int) Math.min(getNeededEnergy(i), energy);
        if (action.execute() && accepted > 0) {
            cell.energy += accepted;
            cell.setChanged();
        }
        return energy - accepted;
    }
    @Override public long extractEnergy(int i, long amount, Action action) { return 0; }
}
