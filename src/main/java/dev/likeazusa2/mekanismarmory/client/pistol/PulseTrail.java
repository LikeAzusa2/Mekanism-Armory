package dev.likeazusa2.mekanismarmory.client.pistol;

import net.minecraft.world.phys.Vec3;

/** A fixed five-tick trail. Interpolate only between positions actually received from the server. */
final class PulseTrail {
    static final int HISTORY = 5;
    // Both moving ends can occupy a fraction of their segment.
    private final Vec3[] points = new Vec3[HISTORY + 2];
    private Vec3 lastPosition;
    private int size;
    private boolean moved;
    boolean reported;

    PulseTrail(Vec3 anchor, Vec3 position) {
        points[0] = anchor;
        lastPosition = position;
        size = 1;
    }

    void update(Vec3 position, boolean full) {
        moved = false;
        if (!full) {
            size = 0;
            return;
        }
        if (size > 0 && lastPosition.distanceToSqr(position) < 1E-8) return;
        int count = Math.min(size, points.length - 1);
        System.arraycopy(points, 0, points, 1, count);
        points[0] = lastPosition = position;
        size = count + 1;
        moved = count != 0;
    }

    int segments() {
        return Math.max(0, size - 1);
    }

    /** Repeated snapshots hold still. They must not replay the final segment during the afterglow. */
    Vec3 point(int index, float partial) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException(index);
        float phase = Math.clamp(partial, 0, 1);
        if (moved && index == 0) return points[1].lerp(points[0], phase);
        if (index == HISTORY + 1) return moved ? points[index].lerp(points[index - 1], phase) : points[index - 1];
        return points[index];
    }
}
