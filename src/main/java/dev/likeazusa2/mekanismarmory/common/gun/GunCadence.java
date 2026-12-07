package dev.likeazusa2.mekanismarmory.common.gun;

/** Exact server cadence: 17 units per tick makes 240, 400 and 680 RPM integral. */
public final class GunCadence {
    public static final int UNITS_PER_TICK = 17;

    private GunCadence() {
    }

    public static long time(long tick) {
        return tick * UNITS_PER_TICK;
    }

    public static long afterShot(long now, Long previousDeadline, int interval) {
        if (interval < UNITS_PER_TICK) {
            throw new IllegalArgumentException("interval shorter than a server tick");
        }
        //Only the sub-tick remainder carries forward. Pauses, starvation and reload never build a catch-up queue.
        long base = previousDeadline != null && now >= previousDeadline && now - previousDeadline < UNITS_PER_TICK
              ? previousDeadline : now;
        return base + interval;
    }
}
