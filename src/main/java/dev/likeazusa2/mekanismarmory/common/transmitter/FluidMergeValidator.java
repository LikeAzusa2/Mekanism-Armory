package dev.likeazusa2.mekanismarmory.common.transmitter;

import java.util.HashSet;
import java.util.Set;
import mekanism.common.content.network.FluidNetwork;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.content.network.transmitter.Transmitter;
import mekanism.common.lib.transmitter.CompatibleTransmitterValidator.CompatibleFluidTransmitterValidator;

/**
 * The network sums capacities in longs but its tank holds one int-sized FluidStack. Refuse a join
 * that would discard stored fluid. The path finder visits each orphan once, but can touch the same
 * existing network from multiple faces, and that network may already have pending additions.
 */
public final class FluidMergeValidator extends CompatibleFluidTransmitterValidator {
    private int stored;
    private Set<FluidNetwork> counted;

    public FluidMergeValidator(MechanicalPipe start) {
        super(start);
    }

    @Override
    public boolean isTransmitterCompatible(Transmitter<?, ?, ?> transmitter) {
        if (!(transmitter instanceof MechanicalPipe pipe)) return false;
        int amount = pipe.getShare().getAmount();
        if (amount > Integer.MAX_VALUE - stored || !super.isTransmitterCompatible(transmitter)) return false;
        stored += amount;
        return true;
    }

    @Override
    public boolean isNetworkCompatible(FluidNetwork network) {
        if (counted != null && counted.contains(network)) return true;
        int amount = network.getTransmitterValidator() instanceof FluidMergeValidator pending
              ? pending.stored : network.fluidTank.getFluidAmount();
        if (amount > Integer.MAX_VALUE - stored || !super.isNetworkCompatible(network)) return false;
        if (amount > 0) {
            if (counted == null) counted = new HashSet<>();
            counted.add(network);
            stored += amount;
        }
        return true;
    }
}
