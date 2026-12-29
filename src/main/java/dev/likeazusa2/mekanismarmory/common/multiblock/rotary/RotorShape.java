package dev.likeazusa2.mekanismarmory.common.multiblock.rotary;

import static dev.likeazusa2.mekanismarmory.common.multiblock.StructureClearance.isClear;
import static dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingCasing.available;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import static dev.likeazusa2.mekanismarmory.common.multiblock.rotary.PhaseRotary.*;

record RotorShape(BlockPos min, BlockPos max, int rings, int resonant, List<BlockPos> ports) {
    static @Nullable RotorShape find(Level world, BlockPos controller, Direction facing) {
        Direction axis = facing.getOpposite(), across = facing.getClockWise();
        var ports = new ArrayList<BlockPos>();
        int strong = 0;
        var cursor = new BlockPos.MutableBlockPos();
        for (int z = 0; z <= 16; z++) {
            var start = controller.relative(axis, z);
            var a = start.relative(across, -3);
            var b = start.relative(across, 3);
            var min = new BlockPos(Math.min(controller.getX(), Math.min(a.getX(), b.getX())), controller.getY(),
                  Math.min(controller.getZ(), Math.min(a.getZ(), b.getZ())));
            var max = new BlockPos(Math.max(controller.getX(), Math.max(a.getX(), b.getX())), controller.getY()+7,
                  Math.max(controller.getZ(), Math.max(a.getZ(), b.getZ())));
            if (!world.hasChunksAt(min, max)) return null;
            boolean coil = (z & 1) == 1;
            boolean end = z > 0 && !coil && !world.getBlockState(start.above()).is(GLASS.get());
            for (int x = -3; x <= 3; x++) {
                var base = start.relative(across, x);
                var floor = world.getBlockState(base);
                if (floor.is(PORT.get())) ports.add(base);
                else if (!base.equals(controller) && !available(floor, CASING.get())) return null;
                if (z == 0) continue;
                for (int y = 1; y <= 7; y++) {
                    int radius = Math.abs(x) + Math.abs(y - 4);
                    if (radius > 4) continue;
                    var state = world.getBlockState(cursor.setWithOffset(base, 0, y, 0));
                    if (end || radius < 3) {
                        if (!isClear(state)) return null;
                    } else if (!coil) {
                        if (!state.is(GLASS.get())) return null;
                    } else if (state.is(RESONANT.get())) strong++;
                    else if (!state.is(RADIANT.get())) return null;
                }
            }
            if (end) return new RotorShape(min, max, z / 2, strong, List.copyOf(ports));
        }
        return null;
    }

    boolean contains(BlockPos pos) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getY() >= min.getY()
              && pos.getY() <= max.getY() && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }
}
