package dev.likeazusa2.mekanismarmory.common.multiblock.rotary;

import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.energy.IStrictEnergyHandler;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** One endpoint per physical port. Retained handlers must stop working on disassembly or mode change. */
final class RotorPort implements IFluidHandler, IChemicalHandler, IStrictEnergyHandler {
    private final Rotor rotor;
    private final BlockPos pos;
    final int mode;
    RotorPort(Rotor rotor, BlockPos pos, int mode) {
        this.rotor = rotor;
        this.pos = pos;
        this.mode = mode;
    }

    private boolean live() {
        if (!rotor.bound(pos, this)) return false;
        var state = rotor.getLevel().getBlockState(pos);
        return state.is(PhaseRotary.PORT.get()) && state.getValue(PhaseRotary.MODE) == mode;
    }

    @Override public int getTanks() { return mode == 1 ? 1 : 0; }
    @Override public int getTankCapacity(int tank) { return tank == 0 && mode == 1 ? rotor.tankCapacity() : 0; }
    @Override public FluidStack getFluidInTank(int tank) {
        return tank == 0 && mode == 1 && live() ? rotor.contents[0].fluid().copyWithAmount(rotor.stored[0]) : FluidStack.EMPTY;
    }

    @Override public boolean isFluidValid(int tank, FluidStack stack) {
        return tank == 0 && mode == 1 && rotor.feed == 0 && live() && rotor.accepts(Product.of(stack));
    }
    @Override public int fill(FluidStack stack, FluidAction action) {
        if (mode != 1 || rotor.feed != 0 || stack.isEmpty() || !live()) return 0;
        int n = Math.min(rotor.tankCapacity() - rotor.stored[0], stack.getAmount());
        if (n <= 0) return 0;
        var type = rotor.contents[0];
        if (!FluidStack.isSameFluidSameComponents(stack, type.fluid())) type = Product.of(stack);
        if (!rotor.accepts(type)) return 0;
        if (action.execute()) rotor.insert(type, n);
        return n;
    }
    @Override public FluidStack drain(FluidStack stack, FluidAction action) {
        if (stack.isEmpty() || !FluidStack.isSameFluidSameComponents(stack, rotor.contents[0].fluid())) return FluidStack.EMPTY;
        return drain(stack.getAmount(), action);
    }
    @Override public FluidStack drain(int amount, FluidAction action) {
        if (amount <= 0 || mode != 1 || rotor.feed == 0 && !rotor.paused || !live()) return FluidStack.EMPTY;
        int n = Math.min(amount, rotor.stored[0]);
        if (n <= 0) return FluidStack.EMPTY;
        if (action.execute()) {
            rotor.stored[0] -= n;
            rotor.setChanged();
        }
        return rotor.contents[0].fluid().copyWithAmount(n);
    }

    @Override public int getChemicalTanks() { return mode == 2 ? 1 : 0; }
    @Override public long getChemicalTankCapacity(int tank) { return tank == 0 && mode == 2 ? rotor.tankCapacity() : 0; }
    @Override public boolean isValid(int tank, ChemicalStack stack) {
        return tank == 0 && mode == 2 && rotor.feed == 1 && live() && rotor.accepts(Product.of(stack));
    }
    @Override public ChemicalStack getChemicalInTank(int tank) {
        return tank == 0 && mode == 2 && live() ? rotor.contents[1].chemical().copyWithAmount(rotor.stored[1]) : ChemicalStack.EMPTY;
    }
    @Override public void setChemicalInTank(int tank, ChemicalStack stack) { }
    @Override public ChemicalStack insertChemical(int tank, ChemicalStack stack, Action action) {
        if (tank != 0 || mode != 2 || rotor.feed != 1 || stack.isEmpty() || !live()) return stack;
        int n = (int)Math.min(rotor.tankCapacity() - rotor.stored[1], stack.getAmount());
        if (n <= 0) return stack;
        var type = rotor.contents[1];
        if (!ChemicalStack.isSameChemical(stack, type.chemical())) type = Product.of(stack);
        if (!rotor.accepts(type)) return stack;
        if (action.execute()) rotor.insert(type, n);
        return stack.copyWithAmount(stack.getAmount() - n);
    }
    @Override public ChemicalStack extractChemical(int tank, long amount, Action action) {
        if (tank != 0 || mode != 2 || amount <= 0 || rotor.feed == 1 && !rotor.paused || !live()) return ChemicalStack.EMPTY;
        int n = (int)Math.min(amount, rotor.stored[1]);
        if (n <= 0) return ChemicalStack.EMPTY;
        if (action.execute()) {
            rotor.stored[1] -= n;
            rotor.setChanged();
        }
        return rotor.contents[1].chemical().copyWithAmount(n);
    }

    @Override public int getEnergyContainerCount() { return mode == 0 ? 1 : 0; }
    @Override public long getEnergy(int i) { return i == 0 && mode == 0 && live() ? rotor.energy : 0; }
    @Override public void setEnergy(int i, long energy) { }
    @Override public long getMaxEnergy(int i) { return i == 0 && mode == 0 ? rotor.energyCapacity() : 0; }
    @Override public long getNeededEnergy(int i) { return Math.max(0, getMaxEnergy(i) - getEnergy(i)); }
    @Override public long insertEnergy(int i, long energy, Action action) {
        if (i != 0 || mode != 0 || energy <= 0 || !live()) return energy;
        int accepted = (int) Math.min(getNeededEnergy(i), energy);
        if (action.execute() && accepted > 0) {
            rotor.energy += accepted;
            rotor.setChanged();
        }
        return energy - accepted;
    }
    @Override public long extractEnergy(int i, long amount, Action action) { return 0; }
}
