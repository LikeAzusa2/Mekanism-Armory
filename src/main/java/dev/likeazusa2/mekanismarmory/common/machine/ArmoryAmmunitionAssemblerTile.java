package dev.likeazusa2.mekanismarmory.common.machine;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

public final class ArmoryAmmunitionAssemblerTile extends ArmoryIndustryTile {
    public ArmoryAmmunitionAssemblerTile(BlockPos pos, BlockState state) {
        super(ArmoryIndustryRegistration.AMMUNITION_ASSEMBLER, pos, state);
    }

    @Override
    public ArmoryIndustryMachine machine() {
        return ArmoryIndustryMachine.ASSEMBLER;
    }
}
