package dev.likeazusa2.mekanismarmory.common.machine;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class ArmoryPrecisionProcessorTile extends ArmoryIndustryTile {
    public ArmoryPrecisionProcessorTile(BlockPos pos, BlockState state) {
        super(ArmoryIndustryRegistration.PRECISION_PROCESSOR, pos, state);
    }

    @Override
    public ArmoryIndustryMachine machine() {
        return ArmoryIndustryMachine.PRECISION;
    }
}
