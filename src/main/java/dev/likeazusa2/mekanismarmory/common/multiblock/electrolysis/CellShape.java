package dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis;

import static dev.likeazusa2.mekanismarmory.common.multiblock.StructureClearance.isClear;
import static dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingCasing.available;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import static dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Electrolysis.*;

record CellShape(BlockPos min, BlockPos max, int length, int weight, List<BlockPos> ports) {
    static @Nullable CellShape find(Level world, BlockPos controller, Direction facing) {
        var depth = facing.getOpposite();
        var across = facing.getClockWise();
        var origin = controller.below(2).relative(across, -3);
        var pos = new BlockPos.MutableBlockPos();
        var ports = new ArrayList<BlockPos>();
        int weight = 0;
        // Scan one cross section at a time. The middle of a processing section must be air.
        for (int z = 0; z < 18; z++) {
            var start = origin.relative(depth, z);
            var end = start.relative(across, 6).above(4);
            var min = new BlockPos(Math.min(origin.getX(), end.getX()), origin.getY(), Math.min(origin.getZ(), end.getZ()));
            var max = new BlockPos(Math.max(origin.getX(), end.getX()), end.getY(), Math.max(origin.getZ(), end.getZ()));
            if (!world.hasChunksAt(min, max)) return null;
            boolean back = z > 0 && !isClear(world.getBlockState(controller.relative(depth, z)));
            if (back && z < 4) return null;
            for (int x = 0; x <= 6; x++) for (int y = 0; y <= 4; y++) {
                var state = world.getBlockState(pos.setWithOffset(start, across.getStepX() * x, y, across.getStepZ() * x));
                if (pos.equals(controller)) continue;
                boolean side = x == 0 || x == 6;
                if (y == 0 || y == 4 || (side && (z == 0 || back))) {
                    if (!available(state, CASING.get())) return null;
                } else if (z == 0 || back || side) {
                    if (state.is(PORT.get())) ports.add(pos.immutable());
                    else if (!(side ? state.is(GLASS.get()) : available(state, CASING.get()))) return null;
                } else if (x == 2 || x == 4) {
                    if (state.is(RADIANT.get())) weight++;
                    else if (state.is(RESONANT.get())) weight += 2;
                    else return null;
                    if (state.getValue(AXIS) != depth.getAxis()) return null;
                } else if (!isClear(state)) return null;
            }
            if (back) return new CellShape(min, max, z + 1, weight, List.copyOf(ports));
        }
        return null;
    }

    boolean contains(BlockPos pos) {
        return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getY() >= min.getY()
              && pos.getY() <= max.getY() && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
    }
}
