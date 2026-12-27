package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import java.util.HashMap;
import mekanism.api.energy.IEnergyContainer;
import java.util.IdentityHashMap;
import java.util.Map;
import mekanism.common.lib.inventory.HashedItem;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.chemical.IChemicalTank;
import mekanism.api.fluid.IExtendedFluidTank;
import mekanism.common.content.network.ChemicalNetwork;
import mekanism.common.content.network.FluidNetwork;
import mekanism.common.content.network.EnergyNetwork;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.energy.IStrictEnergyHandler;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.integration.energy.EnergyCompatUtils;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.items.IItemHandler;

final class PipeIO {
    private PipeIO() {}

    static Object handler(TileEntityTransmitter tile, Direction face, Kind kind) {
        var level = tile.getLevel();
        var pos = tile.getBlockPos().relative(face);
        if (level == null || !level.hasChunkAt(pos)) return null;
        var neighbor = level.getBlockEntity(pos);
        if (neighbor instanceof TileEntityTransmitter other && (kind == Kind.LOGISTICAL_TRANSPORTER ||
              tile.getTransmitter().getTransmitterNetwork() == other.getTransmitter().getTransmitterNetwork())) return null;
        var side = face.getOpposite();
        if (neighbor instanceof TileEntityTransmitter other) {
            // The controlled face separates two networks, so the normal connection mask is empty.
            // Respect the branch's configured direction before accessing the isolated network.
            var tx = other.getTransmitter();
            var branch = tx.getTransmitterNetwork();
            if (branch == null || !tx.canConnect(side) || tx.isRedstoneActivated()) return null;
            var local = PipeState.find(tile);
            if (local == null || !local.config.enabled) return null;
            int mode = local.config.ports[face.ordinal()].mode;
            var raw = tx.getConnectionTypeRaw(side);
            if (mode == 3 ? !raw.canAccept() : mode != 1 || !raw.canSendTo()) return null;
            return switch (kind) {
                case MECHANICAL_PIPE -> branch instanceof FluidNetwork fluid ? fluid : null;
                case PRESSURIZED_TUBE -> branch instanceof ChemicalNetwork gas ? gas.chemicalTank : null;
                case UNIVERSAL_CABLE -> branch instanceof EnergyNetwork energy ? energy : null;
                default -> null;
            };
        }
        return switch (kind) {
            case LOGISTICAL_TRANSPORTER -> level.getCapability(Capabilities.ITEM.block(),pos,side);
            case MECHANICAL_PIPE -> level.getCapability(Capabilities.FLUID.block(),pos,side);
            case PRESSURIZED_TUBE -> level.getCapability(Capabilities.CHEMICAL.block(),pos,side);
            case UNIVERSAL_CABLE -> EnergyCompatUtils.getStrictEnergyHandler(level,pos,null,neighbor,side);
            default -> null;
        };
    }

    static int slots(Object handler) {
        if (handler == null) return 0;
        return switch(handler) {
            case IItemHandler h -> h.getSlots();
            case IFluidHandler h -> h.getTanks();
            case IExtendedFluidTank t -> 1;
            case IChemicalHandler h -> h.getChemicalTanks();
            case IChemicalTank t -> 1;
            case IEnergyContainer e -> 1;
            case IStrictEnergyHandler h -> h.getEnergyContainerCount();
            default -> 0;
        };
    }

    static Object stack(Object h,int i) {
        return switch(h) {
            case IItemHandler items -> items.getStackInSlot(i);
            case IFluidHandler fluid -> fluid.getFluidInTank(i);
            case IExtendedFluidTank t -> t.getFluid();
            case IChemicalHandler chemicals -> chemicals.getChemicalInTank(i);
            case IChemicalTank t -> t.getStack();
            case IEnergyContainer e -> e.getEnergy();
            case IStrictEnergyHandler power -> power.getEnergy(i);
            default -> 0L;
        };
    }

    // When a drawer has many resource types a single pull may probe it dozens of times.
    // Reuse totals only within this synchronous search and discard them before the next transfer.
    static final class InventoryScan {
        private final Map<HashedItem,Long> counts = new HashMap<>();
        private double fraction;

        InventoryScan(IItemHandler items) {
            int size = items.getSlots();
            for (int i=0;i<size;i++) {
                ItemStack stack = items.getStackInSlot(i);
                if (stack.isEmpty()) continue;
                counts.merge(HashedItem.raw(stack),(long)stack.getCount(),Long::sum);
                int max = Math.min(items.getSlotLimit(i),stack.getMaxStackSize());
                if (max>0) fraction += stack.getCount() / (double)max;
            }
            fraction /= size;
        }
    }

    private static InventoryScan scan(PipeState state, IItemHandler items) {
        if (state.scans==null) state.scans = new IdentityHashMap<>();
        return state.scans.computeIfAbsent(items, InventoryScan::new);
    }

    static long stored(PipeState state, Object h, Shipment resource) {
        if (state.scanning && h instanceof IItemHandler items && items.getSlots()>64 && resource.sample() instanceof ItemStack stack) {
            return scan(state,items).counts.getOrDefault(HashedItem.raw(stack),0L);
        }
        long total = 0;
        for (int i=0, size=slots(h);i<size;i++) {
            var stack = stack(h,i);
            if (resource.same(stack)) total += Math.min(Long.MAX_VALUE-total, Shipment.of(resource.face(),stack).amount());
        }
        return total;
    }

    static double fullness(PipeState state,Object h) {
        if (state.scanning && h instanceof IItemHandler items && items.getSlots()>64) return scan(state,items).fraction;
        double n = 0;
        int size = slots(h);
        if (size == 0) return 1;
        for(int i=0; i<size; i++) {
            double max = switch (h) {
                case IItemHandler items -> Math.min(items.getSlotLimit(i), items.getStackInSlot(i).getMaxStackSize());
                case IFluidHandler fluid -> fluid.getTankCapacity(i);
                case IExtendedFluidTank t -> t.getCapacity();
                case IChemicalHandler chemicals -> chemicals.getChemicalTankCapacity(i);
                case IChemicalTank t -> t.getCapacity();
                case IEnergyContainer e -> e.getMaxEnergy();
                case IStrictEnergyHandler power -> power.getMaxEnergy(i);
                default -> 0;
            };
            if (max > 0) n += Shipment.of(Direction.UP,stack(h,i)).amount()/max;
        }
        return n / size;
    }

    static Shipment extract(Object h, int slot, Shipment wanted, boolean simulate) {
        long n = wanted.amount();
        Object result = switch (h) {
            case IItemHandler items -> items.extractItem(slot,(int)n,simulate);
            case IFluidHandler fluid -> fluid.drain(((FluidStack)wanted.sample()).copyWithAmount((int)n),
                  simulate ? FluidAction.SIMULATE : FluidAction.EXECUTE);
            case IChemicalTank t -> t.extract(n,simulate ? Action.SIMULATE : Action.EXECUTE,AutomationType.EXTERNAL);
            case IChemicalHandler chemicals -> chemicals.extractChemical(slot,n,simulate ? Action.SIMULATE : Action.EXECUTE);
            case IStrictEnergyHandler power -> power.extractEnergy(slot,n,simulate ? Action.SIMULATE : Action.EXECUTE);
            default -> 0L;
        };
        return Shipment.of(wanted.face(),result);
    }

    static long insert(Object h, Shipment batch, boolean simulate) {
        long n = batch.amount();
        if (h instanceof IItemHandler items && batch.sample() instanceof ItemStack sample) {
            var rest = sample.copyWithCount((int)n);
            for(int i=0, size=items.getSlots();i<size && !rest.isEmpty();i++) rest = items.insertItem(i,rest,simulate);
            return n-rest.getCount();
        }
        if (h instanceof IExtendedFluidTank tank && batch.sample() instanceof FluidStack sample) {
            return n-tank.insert(sample.copyWithAmount((int)n),simulate?Action.SIMULATE:Action.EXECUTE,AutomationType.EXTERNAL).getAmount();
        }
        if (h instanceof IFluidHandler fluid && batch.sample() instanceof FluidStack sample) {
            return fluid.fill(sample.copyWithAmount((int)n),simulate ? FluidAction.SIMULATE : FluidAction.EXECUTE);
        }
        if (h instanceof IChemicalTank tank && batch.sample() instanceof ChemicalStack sample) {
            return n-tank.insert(sample.copyWithAmount(n),simulate ? Action.SIMULATE : Action.EXECUTE,AutomationType.EXTERNAL).getAmount();
        }
        if (h instanceof IChemicalHandler chemicals && batch.sample() instanceof ChemicalStack sample) {
            return n-chemicals.insertChemical(sample.copyWithAmount(n), simulate ? Action.SIMULATE : Action.EXECUTE).getAmount();
        }
        if (h instanceof IEnergyContainer container && batch.sample() instanceof Long)
            return n-container.insert(n,simulate?Action.SIMULATE:Action.EXECUTE,AutomationType.EXTERNAL);
        if (h instanceof IStrictEnergyHandler power && batch.sample() instanceof Long) {
            return n-power.insertEnergy(n,simulate ? Action.SIMULATE : Action.EXECUTE);
        }
        return 0;
    }
}
