package dev.likeazusa2.mekanismarmory.common.multiblock;

import java.util.Collection;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.common.capabilities.energy.BasicEnergyContainer;
import mekanism.common.integration.energy.BlockEnergyCapabilityCache;
import mekanism.common.util.CableUtils;

/** One metered outlet per structure. An adjacent network can pull before or after the controller ticks. */
final class CoronaOutput extends BasicEnergyContainer {
    private final ArmoryMultiblockTile owner;
    private final ArmoryMultiblockData data;
    private long tick = Long.MIN_VALUE;
    private long transferred;
    private boolean pushing;

    CoronaOutput(ArmoryMultiblockTile owner, ArmoryMultiblockData data) {
        super(data.kind.energyCapacity, type -> data.isFormed(), type -> type == AutomationType.INTERNAL && data.isFormed(), data);
        this.owner = owner;
        this.data = data;
    }

    void beginTick(long now) {
        if (tick != now) {
            data.lastExported = tick == now - 1 ? transferred : 0;
            tick = now;
            transferred = 0;
        }
    }

    @Override public long extract(long requested, Action action, AutomationType type) {
        if (pushing && type != AutomationType.INTERNAL) return 0;
        if (owner.getLevel() != null) beginTick(owner.getLevel().getGameTime());
        long amount = super.extract(Math.min(requested, ArmoryMultiblockData.CORONA_RATE - transferred), action, type);
        if (action.execute()) transferred += amount;
        return amount;
    }

    void emit(Collection<BlockEnergyCapabilityCache> targets) {
        if (pushing || targets.isEmpty() || transferred >= ArmoryMultiblockData.CORONA_RATE) return;
        pushing = true;
        try {
            // CableUtils simulates INTERNAL extraction, offers it, then extracts only the accepted amount.
            CableUtils.emit(targets, this, ArmoryMultiblockData.CORONA_RATE - transferred);
        } finally {
            pushing = false;
        }
    }
}
