package dev.likeazusa2.mekanismarmory.client.disintegration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Read-only native block shapes; strict per-rig tick budgets prevent huge modded meshes scanning the world. */
final class DisintegrationTerrain implements DisintegrationRig.Terrain {
    private static final int MAX_BLOCKS = 2_048;
    private static final int MAX_QUERY_BLOCKS = 512;
    private static final int MAX_SHAPES = 4_096;
    private final ClientLevel level;
    private final Map<Long, List<VoxelShape>> cache = new HashMap<>();
    private int shapes;

    DisintegrationTerrain(ClientLevel level) { this.level = level; }

    @Override
    public Vec3 move(AABB box, Vec3 delta) {
        if (delta.lengthSqr() < 1.0e-18) return Vec3.ZERO;
        List<VoxelShape> collisions = collisions(box.expandTowards(delta));
        if (collisions == null) return Vec3.ZERO; // Budget/unloaded terrain: stop, never clip through an untested wall.
        double y = Shapes.collide(Direction.Axis.Y, box, collisions, delta.y);
        AABB moved = box.move(0, y, 0);
        double x = Shapes.collide(Direction.Axis.X, moved, collisions, delta.x);
        moved = moved.move(x, 0, 0);
        double z = Shapes.collide(Direction.Axis.Z, moved, collisions, delta.z);
        return new Vec3(x, y, z);
    }

    @Override
    public boolean free(AABB box) {
        List<VoxelShape> collisions = collisions(box);
        if (collisions == null) return false;
        VoxelShape target = Shapes.create(box.deflate(1.0e-6));
        for (VoxelShape shape : collisions) {
            if (Shapes.joinIsNotEmpty(target, shape, net.minecraft.world.phys.shapes.BooleanOp.AND)) return false;
        }
        return true;
    }

    private List<VoxelShape> collisions(AABB box) {
        // Include neighbor cells whose native collision shape extends beyond its own block (e.g. fences).
        int x0 = (int)Math.floor(box.minX) - 1, x1 = (int)Math.floor(box.maxX) + 1;
        int y0 = (int)Math.floor(box.minY) - 1, y1 = (int)Math.floor(box.maxY) + 1;
        int z0 = (int)Math.floor(box.minZ) - 1, z1 = (int)Math.floor(box.maxZ) + 1;
        if ((long)(x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1) > MAX_QUERY_BLOCKS) return null;
        List<VoxelShape> result = new ArrayList<>();
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
            long key = BlockPos.asLong(x, y, z);
            List<VoxelShape> block = cache.get(key);
            if (block == null) {
                if (cache.size() >= MAX_BLOCKS) return null;
                BlockPos pos = new BlockPos(x, y, z);
                if (!level.hasChunkAt(pos)) return null;
                VoxelShape shape = level.getBlockState(pos).getCollisionShape(level, pos);
                if (!shape.isEmpty() && ++shapes > MAX_SHAPES) return null;
                block = shape.isEmpty() ? List.of() : List.of(shape.move(x, y, z));
                cache.put(key, block);
            }
            result.addAll(block);
        }
        return result;
    }
}
