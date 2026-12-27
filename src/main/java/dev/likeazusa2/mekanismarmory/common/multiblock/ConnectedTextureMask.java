package dev.likeazusa2.mekanismarmory.common.multiblock;

import java.util.Arrays;
import java.util.stream.IntStream;

/** Clockwise cardinal bits U,R,D,L followed by UR,RD,DL,LU. Unsupported diagonals are irrelevant. */
public final class ConnectedTextureMask {
    public static final int[] STATES = IntStream.range(0, 256).map(ConnectedTextureMask::canonical).distinct().sorted().toArray();
    private static final int[] TILES = IntStream.range(0, 256)
          .map(mask -> Arrays.binarySearch(STATES, canonical(mask))).toArray();
    public static int canonical(int mask) {
        int result = mask & 15;
        for (int i = 0; i < 4; i++) {
            int sides = (1 << i) | (1 << ((i + 1) % 4));
            if ((mask & sides) == sides && (mask & (16 << i)) != 0) result |= 16 << i;
        }
        return result;
    }
    public static int tile(int mask) { return TILES[mask & 255]; }
    private ConnectedTextureMask() { }
}
