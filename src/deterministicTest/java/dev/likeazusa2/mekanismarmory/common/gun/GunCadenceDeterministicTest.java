package dev.likeazusa2.mekanismarmory.common.gun;

import java.util.ArrayList;
import java.util.List;

/** Pure production scheduler checks; no Minecraft bootstrap or simulated damage immunity resets. */
public final class GunCadenceDeterministicTest {
    private static int assertions;

    public static void main(String[] args) {
        check(GunCadence.UNITS_PER_TICK == 17 && GunCadence.time(1_200) == 20_400,
              "The cadence clock must use 17 units per tick");
        schedule(30, 680);
        schedule(51, 400);
        schedule(85, 240);
        List<Long> fast = shots(53, 30);
        check(fast.size() == 30 && fast.get(29) == 52, "A 680 RPM thirty-round magazine ends at tick 52");
        check(fast.subList(0, 10).equals(List.of(0L, 2L, 4L, 6L, 8L, 9L, 11L, 13L, 15L, 16L)),
              "680 RPM must carry fractions rather than round every interval up to two ticks");
        check(GunCadence.afterShot(34, 30L, 30) == 60, "Four units of lateness carry forward");
        check(GunCadence.afterShot(46, 30L, 30) == 60, "Sixteen units still carry forward");
        check(GunCadence.afterShot(47, 30L, 30) == 77, "A full tick of lateness must reset the phase");
        check(GunCadence.afterShot(1_700, 30L, 30) == 1_730, "Stalls must never build catch-up debt");
        check(GunCadence.afterShot(34, null, 85) == 119, "A first shot starts at the current clock");
        check(GunCadence.afterShot(34, 30L, 85) == 115, "A mode change preserves the previous fractional deadline");
        for (int invalid : new int[]{Integer.MIN_VALUE, -1, 0, 16}) {
            boolean rejected = false;
            try { GunCadence.afterShot(0, null, invalid); }
            catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "Sub-tick interval must be rejected: " + invalid);
        }
        System.out.println("GunCadence deterministic assertions: " + assertions);
    }

    private static void schedule(int interval, int rpm) {
        List<Long> observed = shots(1_200, interval);
        check(observed.size() == rpm, "Actual scheduler minute must emit " + rpm + " shots, got " + observed.size());
        for (int n = 0; n < observed.size(); n++) {
            long expectedTick = (n * (long) interval + 16) / 17;
            check(observed.get(n) == expectedTick, "Shot " + n + " at " + rpm + " RPM must occur on " + expectedTick);
        }
    }

    private static List<Long> shots(int ticks, int interval) {
        List<Long> result = new ArrayList<>();
        Long deadline = null;
        for (long tick = 0; tick < ticks; tick++) {
            long now = GunCadence.time(tick);
            if (deadline == null || now >= deadline) {
                result.add(tick);
                deadline = GunCadence.afterShot(now, deadline, interval);
                check(deadline > now, "An accepted shot cannot allow a second shot on the same tick");
            }
        }
        return result;
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(message);
    }
}
