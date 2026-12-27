package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.energy.IStrictEnergyHandler;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.integration.energy.EnergyCompatUtils;
import mekanism.common.registration.impl.TileEntityTypeDeferredRegister.BlockEntityTypeBuilder;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

/** Insert-only view; always re-check the live face even if a neighbor kept an old capability. */
public record PipeInlet(TileEntityTransmitter tile, Direction face)
      implements IItemHandler, IFluidHandler, IChemicalHandler, IStrictEnergyHandler {

    public static <T extends TileEntityTransmitter> void register(BlockEntityTypeBuilder<T> builder, Kind kind) {
        switch (kind) {
            case LOGISTICAL_TRANSPORTER -> builder.with(Capabilities.ITEM.block(),PipeInlet::get);
            case PRESSURIZED_TUBE -> builder.with(Capabilities.CHEMICAL.block(),PipeInlet::get);
            case MECHANICAL_PIPE -> builder.with(Capabilities.FLUID.block(),PipeInlet::get);
            case UNIVERSAL_CABLE -> {
                builder.with(Capabilities.STRICT_ENERGY.block(),PipeInlet::get);
                builder.with(Capabilities.ENERGY.block(), (tile,side) -> {
                    var inlet = get(tile,side);
                    return inlet == null ? null : (net.neoforged.neoforge.energy.IEnergyStorage)
                          EnergyCompatUtils.wrapStrictEnergyHandler(Capabilities.ENERGY.block(),inlet);
                });
            }
            default -> {}
        }
    }

    private static PipeInlet get(TileEntityTransmitter tile, Direction side) {
        if (side == null) return null;
        var state = PipeState.find(tile);
        return state != null && state.config.enabled && state.config.ports[side.ordinal()].mode == 2 ? new PipeInlet(tile,side) : null;
    }

    private long accept(Object stack, boolean simulate) {
        if (tile.isRemoved() || !tile.isLoaded() || tile.getLevel() == null || tile.getLevel().isClientSide) return 0;
        var state = PipeState.find(tile);
        if (state == null || !state.config.enabled || state.config.ports[face.ordinal()].mode != 2) return 0;
        return RouteEngine.receive(tile,state,Shipment.of(face,stack),simulate);
    }

    public int getSlots() { return 1; }
    public int getSlotLimit(int i) {
        var state=PipeState.find(tile);
        if(state==null || !state.config.wireless)return 64;
        int ceiling=1024<<Wireless.tier(tile);
        long limit=state.config.ports[face.ordinal()].limit;
        return limit>0?(int)Math.min(limit,ceiling):ceiling;
    }
    public ItemStack getStackInSlot(int i) { return ItemStack.EMPTY; }
    public boolean isItemValid(int i, ItemStack stack) { return i == 0 && !stack.isEmpty(); }
    public ItemStack extractItem(int i, int n, boolean simulate) { return ItemStack.EMPTY; }
    public ItemStack insertItem(int i, ItemStack stack, boolean simulate) {
        if (!isItemValid(i,stack)) return stack;
        int sent = (int)accept(stack,simulate);
        return sent == 0 ? stack : stack.copyWithCount(stack.getCount()-sent);
    }

    public int getTanks() { return 1; }
    public FluidStack getFluidInTank(int i) { return FluidStack.EMPTY; }
    public int getTankCapacity(int i) { return Integer.MAX_VALUE; }
    public boolean isFluidValid(int i, FluidStack stack) { return i == 0 && !stack.isEmpty(); }
    public FluidStack drain(FluidStack stack, FluidAction action) { return FluidStack.EMPTY; }
    public FluidStack drain(int n, FluidAction action) { return FluidStack.EMPTY; }
    public int fill(FluidStack stack, FluidAction action) { return (int)accept(stack,action.simulate()); }

    public int getChemicalTanks() { return 1; }
    public long getChemicalTankCapacity(int i) { return Long.MAX_VALUE; }
    public ChemicalStack getChemicalInTank(int i) { return ChemicalStack.EMPTY; }
    public boolean isValid(int i, ChemicalStack stack) { return i == 0 && !stack.isEmpty(); }
    public void setChemicalInTank(int i,ChemicalStack stack) {}
    public ChemicalStack extractChemical(int i,long n,Action action) { return ChemicalStack.EMPTY; }
    public ChemicalStack insertChemical(int i,ChemicalStack stack,Action action) {
        if (!isValid(i,stack)) return stack;
        return stack.copyWithAmount(stack.getAmount()-accept(stack,action.simulate()));
    }

    public int getEnergyContainerCount() { return 1; }
    public long getEnergy(int i) { return 0; }
    public void setEnergy(int i,long n) {}
    public long getMaxEnergy(int i) { return Long.MAX_VALUE; }
    public long getNeededEnergy(int i) { return Long.MAX_VALUE; }
    public long extractEnergy(int i,long n,Action action) { return 0; }
    public long insertEnergy(int i,long n,Action action) { return i==0 ? n-accept(n,action.simulate()) : n; }
}
