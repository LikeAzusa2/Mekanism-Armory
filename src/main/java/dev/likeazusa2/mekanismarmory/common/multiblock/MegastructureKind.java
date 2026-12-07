package dev.likeazusa2.mekanismarmory.common.multiblock;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Fixed templates. Coordinates are relative to the minimum external corner. */
public enum MegastructureKind {
    FUSION("antimatter_fusion_reactor", 9, 7, 9, 64_000_000_000L, 0x59D9F0),
    SYNTHESIS("antimatter_synthesis_array", 11, 7, 7, 64_000_000_000L, 0x70C9C2),
    CONDENSER("dark_matter_condenser", 9, 9, 9, 20_000_000_000L, 0xB280E5);

    public final String id;
    public final int sizeX, sizeY, sizeZ, color;
    public final long energyCapacity;

    MegastructureKind(String id, int x, int y, int z, long capacity, int color) {
        this.id = id; sizeX = x; sizeY = y; sizeZ = z; energyCapacity = capacity; this.color = color;
    }

    public String blockId(StructurePart role) { return id + "_" + role.id; }

    public boolean supports(StructurePart role) { return role != StructurePart.INJECTOR || this == FUSION; }

    public Map<BlockPos, Internal> internals(boolean rotated) {
        Map<BlockPos, Internal> result = new LinkedHashMap<>();
        int cx = sizeX / 2, cy = sizeY / 2, cz = sizeZ / 2;
        add(result, cx, cy, cz, StructurePart.CORE, Direction.NORTH, rotated);
        if (this == SYNTHESIS) {
            for (int x : new int[]{1, 2, 3, 7, 8, 9}) {
                add(result, x, cy, cz, StructurePart.COIL, x < cx ? Direction.EAST : Direction.WEST, rotated);
            }
        } else {
            add(result, 1, cy, cz, StructurePart.COIL, Direction.EAST, rotated);
            add(result, sizeX - 2, cy, cz, StructurePart.COIL, Direction.WEST, rotated);
            add(result, cx, cy, 1, StructurePart.COIL, Direction.SOUTH, rotated);
            add(result, cx, cy, sizeZ - 2, StructurePart.COIL, Direction.NORTH, rotated);
            StructurePart vertical = this == FUSION ? StructurePart.INJECTOR : StructurePart.COIL;
            add(result, cx, 1, cz, vertical, Direction.UP, rotated);
            add(result, cx, sizeY - 2, cz, vertical, Direction.DOWN, rotated);
        }
        return result;
    }

    private void add(Map<BlockPos, Internal> target, int x, int y, int z, StructurePart role, Direction facing, boolean rotated) {
        target.put(rotated ? new BlockPos(sizeZ - 1 - z, y, x) : new BlockPos(x, y, z),
              new Internal(role, rotated && facing.getAxis().isHorizontal() ? facing.getClockWise() : facing));
    }

    public record Internal(StructurePart role, Direction facing) { }
}
