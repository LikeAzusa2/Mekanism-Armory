package dev.likeazusa2.mekanismarmory.common.multiblock;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** The two-block-wide metal band carries one continuous track, mirrored in all eight octants. */
public final class CoronaTracks {
    private static final int RADIUS = 10;
    private static final int SIZE = 2 * RADIUS + 1;
    private static final byte[] RING = new byte[SIZE * SIZE];

    static {
        for (int x = -RADIUS; x <= RADIUS; x++) {
            for (int h = -RADIUS; h <= RADIUS; h++) {
                if (!onTrack(x, h)) continue;
                int connections = (onTrack(x, h + 1) ? 1 : 0) | (onTrack(x + 1, h) ? 2 : 0)
                      | (onTrack(x, h - 1) ? 4 : 0) | (onTrack(x - 1, h) ? 8 : 0);
                RING[index(x, h)] = (byte) connections;
            }
        }
    }

    private static boolean onTrack(int x, int h) {
        int a = Math.max(Math.abs(x), Math.abs(h)), b = Math.min(Math.abs(x), Math.abs(h));
        return switch (a) {
            case 10 -> b <= 3;
            case 9 -> b >= 3 && b <= 5;
            case 8 -> b == 5 || b == 6;
            case 7 -> b == 6 || b == 7;
            default -> false;
        };
    }

    private static int index(int x, int h) {
        return (h + RADIUS) * SIZE + x + RADIUS;
    }

    /** World-space bits: up, positive horizontal, down, negative horizontal. */
    public static int ringMask(int x, int h) {
        return x < -RADIUS || x > RADIUS || h < -RADIUS || h > RADIUS ? 0 : RING[index(x, h)];
    }

    public static boolean routed(StructurePart role) {
        return role == StructurePart.INDUCTION_RING || role == StructurePart.ENERGY_BRIDGE;
    }

    // Only the master receives the multiblock bounds on the client. Put the axis and four track
    // bits into the existing formation packet so chunk workers never have to search for a master.
    public static byte route(ArmoryMultiblockData data, BlockPos pos, StructurePart role) {
        if (!data.isFormed() || data.getBounds() == null) return 0;
        int route = data.rotated ? 2 : 1;
        if (role == StructurePart.INDUCTION_RING) {
            BlockPos min = data.getMinPos();
            int x = data.rotated ? pos.getZ() - min.getZ() : pos.getX() - min.getX();
            route |= ringMask(x - RADIUS, pos.getY() - min.getY() - CoronaGenerator.CENTER_Y) << 2;
        }
        return (byte) route;
    }

    /** Project the track into a face's own UV plane. The two opposite ring faces mirror U. */
    public static int faceMask(StructurePart role, int route, Direction face) {
        if (route == 0) return 0;
        boolean rotated = (route & 2) != 0;
        boolean end = face.getAxis() == (rotated ? Direction.Axis.X : Direction.Axis.Z);
        if (role == StructurePart.ENERGY_BRIDGE) {
            if (end) return 0;
            return !rotated && face.getAxis().isVertical() ? 5 : 10;
        }
        if (!end) return 0;
        int mask = route >> 2;
        return face == Direction.NORTH || face == Direction.EAST
              ? (mask & 5) | ((mask & 2) << 2) | ((mask & 8) >> 2) : mask;
    }

    private CoronaTracks() { }
}
