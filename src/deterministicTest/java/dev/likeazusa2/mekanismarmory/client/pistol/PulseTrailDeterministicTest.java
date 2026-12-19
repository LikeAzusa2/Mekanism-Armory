package dev.likeazusa2.mekanismarmory.client.pistol;

import net.minecraft.world.phys.Vec3;

/** Positions used here are synthetic game coordinates. The sampler never needs a running client. */
public final class PulseTrailDeterministicTest {
    private static int assertions;

    private PulseTrailDeterministicTest() {
    }

    public static void run() {
        Vec3 anchor = new Vec3(20_000_000.12, 74.0, -20_000_000.04);
        Vec3 spawn = anchor.add(.05, -.04, .12);
        PulseTrail trail = new PulseTrail(anchor, spawn);
        trail.update(spawn, true);
        check(trail.segments() == 0, "No phantom movement from the local visual anchor");
        equal(anchor, trail.point(0, .5F));
        Vec3[] positions = new Vec3[17];
        positions[0] = anchor;
        for (int tick = 1; tick < positions.length; tick++) {
            positions[tick] = anchor.add(2.4 * tick, Math.sin(tick / 5D), .08 * tick * tick);
            trail.update(positions[tick], true);
            check(trail.segments() == Math.min(tick, PulseTrail.HISTORY + 1), "Fixed history bound");
            for (int frame = 0; frame <= 24; frame++) {
                float phase = frame / 24F;
                equal(positions[tick - 1].lerp(positions[tick], phase), trail.point(0, phase));
                for (int j = 1; j <= Math.min(tick, PulseTrail.HISTORY); j++) {
                    equal(positions[tick - j], trail.point(j, phase));
                }
                if (tick > PulseTrail.HISTORY) {
                    int tail = tick - PulseTrail.HISTORY;
                    equal(positions[tail - 1].lerp(positions[tail], phase), trail.point(trail.segments(), phase));
                }
            }
        }
        for (int tick = 0; tick < 3; tick++) {
            trail.update(positions[16], true);
            for (int frame = 0; frame <= 24; frame++) {
                equal(positions[16], trail.point(0, frame / 24F));
                equal(positions[11], trail.point(trail.segments(), frame / 24F));
            }
        }
        trail.update(positions[16], false);
        check(trail.segments() == 0, "Distant trails collapse");
        trail.update(spawn, true);
        check(trail.segments() == 0, "No line back to stale history on return");
        equal(spawn, trail.point(0, 0));
        trail.update(anchor, true);
        equal(spawn, trail.point(0, -.1F));
        equal(anchor, trail.point(0, 1.1F));
        System.out.println("PASS SP01 visual trajectory: " + assertions + " checks");
    }

    private static void equal(Vec3 a, Vec3 b) {
        check(a.distanceToSqr(b) < 1E-14, "Endpoint or interior sample changed");
    }

    private static void check(boolean valid, String message) {
        assertions++;
        if (!valid) throw new AssertionError(message);
    }
}
