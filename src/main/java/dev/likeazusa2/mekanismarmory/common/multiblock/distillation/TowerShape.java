package dev.likeazusa2.mekanismarmory.common.multiblock.distillation;

import static dev.likeazusa2.mekanismarmory.common.multiblock.StructureClearance.isClear;
import static dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingCasing.available;
import java.util.ArrayList;
import java.util.List;
import mekanism.generators.common.registries.GeneratorsBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import static dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation.*;

public record TowerShape(BlockPos min, int layers, int weight, List<BlockPos> ports) {
    static @Nullable TowerShape find(Level level, BlockPos controller, Direction facing) {
        BlockPos center = controller.relative(facing.getOpposite(), 3);
        for (int offset = -2; offset <= 2; offset++) {
            BlockPos min = center.relative(facing.getClockWise(), offset).offset(-3, 0, -3);
            if (!level.hasChunksAt(min, min.offset(6, 0, 6))) continue;
            // Reject displaced origins before walking all the trays.
            if (!level.getBlockState(min.above()).is(CASING.get()) || !level.getBlockState(min.offset(6, 1, 6)).is(CASING.get())) continue;
            TowerShape shape = check(level, controller, min);
            if (shape != null) return shape;
        }
        return null;
    }

    private static @Nullable TowerShape check(Level level, BlockPos controller, BlockPos min) {
        var ports = new ArrayList<BlockPos>();
        var pos = new BlockPos.MutableBlockPos();
        int layers = 0;
        while (layers < 10 && level.getBlockState(pos.setWithOffset(min, 1, layers + 1, 0)).is(GeneratorsBlocks.REACTOR_GLASS.get())) layers++;
        if (layers == 0) return null;
        int weight = 0;
        for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) {
            boolean edgeX = x == 0 || x == 6, edgeZ = z == 0 || z == 6;
            boolean center = x == 3 && z == 3;
            var floor = level.getBlockState(pos.setWithOffset(min, x, 0, z));
            if (floor.is(PORT.get()) && edgeX != edgeZ) ports.add(pos.immutable());
            else if (!pos.equals(controller) && !available(floor, CASING.get())) return null;
            var roof = level.getBlockState(pos.setWithOffset(min, x, layers + 1, z));
            if (center ? !isClear(roof) : !roof.is(CASING.get())) return null;
            if (!edgeX && !edgeZ && !level.getBlockState(pos.setWithOffset(min, x, layers + 2, z)).is(TOP.get())) return null;
            for (int y = 1; y <= layers; y++) {
                var state = level.getBlockState(pos.setWithOffset(min, x, y, z));
                if (edgeX || edgeZ) {
                    if (!state.is(edgeX && edgeZ ? CASING.get() : GeneratorsBlocks.REACTOR_GLASS.get())) return null;
                } else if (center) {
                    if (!isClear(state)) return null;
                } else if (state.is(RADIANT.get())) weight++;
                else if (state.is(RESONANT.get())) weight += 2;
                else return null;
            }
        }
        return new TowerShape(min, layers, weight, List.copyOf(ports));
    }

    public boolean contains(BlockPos pos) {
        int x = pos.getX() - min.getX(), y = pos.getY() - min.getY(), z = pos.getZ() - min.getZ();
        return x >= 0 && x <= 6 && z >= 0 && z <= 6 && y >= 0 && y <= layers + 2;
    }
}
