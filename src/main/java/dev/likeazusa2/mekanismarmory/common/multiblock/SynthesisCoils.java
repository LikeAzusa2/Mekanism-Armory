package dev.likeazusa2.mekanismarmory.common.multiblock;

import net.minecraft.core.BlockPos;

/** The optional 9 by 5 floor directly above the bottom shell, indexed along the accelerator. */
public final class SynthesisCoils {
    public static final int ROW = 9, ROWS = 5, SLOTS = ROW * ROWS;
    public static final long FULL = (1L << SLOTS) - 1;
    public static final int BASE_RATE = 10, PER_COIL = 10, FULL_BONUS = 40;
    public static final int MAX_RATE = BASE_RATE + PER_COIL * SLOTS + FULL_BONUS;

    private SynthesisCoils() {}

    public static int slot(BlockPos relativeToMin, boolean rotated) {
        if (relativeToMin.getY() != 1) return -1;
        int along = rotated ? relativeToMin.getZ() : relativeToMin.getX();
        int across = rotated ? ROWS + 1 - relativeToMin.getX() : relativeToMin.getZ();
        if (along < 1 || along > ROW || across < 1 || across > ROWS) return -1;
        return (across - 1) * ROW + along - 1;
    }
}
