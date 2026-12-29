package dev.likeazusa2.mekanismarmory.common.multiblock;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

public final class StructureClearance {
    private StructureClearance() { }

    // Only for empty positions. Required parts and unloaded chunks still fail validation.
    public static boolean isClear(BlockState state) {
        return state.isAir() || state.is(Blocks.SNOW);
    }
}
