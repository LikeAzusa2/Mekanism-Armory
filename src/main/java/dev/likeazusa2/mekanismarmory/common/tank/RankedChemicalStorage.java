package dev.likeazusa2.mekanismarmory.common.tank;

import mekanism.api.AutomationType;
import mekanism.api.IContentsListener;
import mekanism.api.chemical.BasicChemicalTank;
import mekanism.api.functions.ConstantPredicates;

/** Matches Mek's non-creative tank. Only internal transfers use the tank's own rate. */
public final class RankedChemicalStorage extends BasicChemicalTank {
    private final ArmoryTanks tanks;

    public RankedChemicalStorage(ArmoryTanks tanks, IContentsListener listener) {
        super(tanks.chemicalCapacity(), ConstantPredicates.alwaysTrueBi(), ConstantPredicates.alwaysTrueBi(),
              ConstantPredicates.alwaysTrue(), null, listener, null);
        this.tanks = tanks;
    }

    @Override
    protected long getInsertRate(AutomationType automation) {
        return automation == AutomationType.INTERNAL ? tanks.chemicalRate() : super.getInsertRate(automation);
    }

    @Override
    protected long getExtractRate(AutomationType automation) {
        return automation == AutomationType.INTERNAL ? tanks.chemicalRate() : super.getExtractRate(automation);
    }
}
