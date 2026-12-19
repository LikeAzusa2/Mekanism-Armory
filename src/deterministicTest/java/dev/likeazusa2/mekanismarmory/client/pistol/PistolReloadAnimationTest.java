package dev.likeazusa2.mekanismarmory.client.pistol;

import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import org.joml.Vector3f;

public final class PistolReloadAnimationTest {
    private PistolReloadAnimationTest() {
    }

    public static void run() {
        checkPulseOrientation();
        for (int rounds = 1; rounds <= 12; rounds++) {
            check(LoadingKind.LOOSE, rounds, 10 + 2 * rounds, true);
            check(LoadingKind.FILL_SWAP, rounds, 26 + 2 * rounds, false);
            check(LoadingKind.SWAP, rounds, 16, true);
            check(LoadingKind.SWAP, rounds, 16, false);
        }
        System.out.println("PASS SP01 reload: 48 sequences, both hands, both views");
    }

    private static void checkPulseOrientation() {
        // P01 extends from -3 to +2.9 in the source mesh. Check the ends as well as the center.
        var right = PistolAnimation.reload(1, 8, 16, LoadingKind.LOOSE, 3, true, 9);
        var left = PistolAnimation.reload(-1, 8, 16, LoadingKind.LOOSE, 3, true, 9);
        float rim = -.08F / 16;
        float lastTail = Float.POSITIVE_INFINITY;
        for (int step = 1; step <= 100; step++) {
            float t = step / 100F;
            var pose = right.pulseTransform(t);
            Vector3f tip = pose.transformPosition(new Vector3f(0, 0, -3F / 16));
            Vector3f tail = pose.transformPosition(new Vector3f(0, 0, 2.9F / 16));
            Vector3f other = left.pulseTransform(t).transformPosition(new Vector3f(0, 0, -3F / 16));
            require(tip.distance(other.mul(-1, 1, 1)) < .00001F, "Both hands turn the tip toward the opening");
            if (step >= 71) {
                require(tip.y < tail.y && tail.y <= lastTail, "Tip first throughout the final descent");
                require(Math.abs(tip.x) < .00001F && Math.abs(tip.z - 2.13F / 16) < .00001F, "Centered at the rim");
                if (step == 71) require(tip.y > rim, "Clear before seating");
                lastTail = tail.y;
            }
        }
        require(lastTail < rim, "No visible tail when the model disappears");
    }

    private static void check(LoadingKind kind, int count, int duration, boolean loaded) {
        int old = loaded ? 12 - count : 0;
        boolean swap = kind == LoadingKind.SWAP;
        float previousPull = 0;
        boolean returning = false;
        int seen = 0;
        int shown = old;
        for (int step = 0; step <= duration * 16; step++) {
            float age = step / 16F;
            var right = PistolAnimation.reload(1, age, duration, kind, count, loaded, old);
            var left = PistolAnimation.reload(-1, age, duration, kind, count, loaded, old);
            if (step == 0 || step == duration * 16) {
                require(right.tilt() == 0 && right.reach() == 0, "Rest at boundaries");
                if (step != 0 || loaded) require(right.pull() == 0, "Seated at rest");
            }
            if (right.pull() < previousPull) returning = true;
            require(!returning || right.pull() <= previousPull, "No bounce on return");
            if (step > 0) require(Math.abs(previousPull - right.pull()) < .04F, "No pull discontinuity");
            previousPull = right.pull();
            require(right.count() == (swap ? 0 : count), "Only loose rounds are animated");
            if (!swap) require(right.rounds() >= shown && right.rounds() <= shown + 1, "No skipped or reversed fills");
            shown = right.rounds();
            int visible = 0;
            for (int i = 0; i < right.count(); i++) {
                float t = right.flight(i);
                if (t <= 0 || t >= 1) continue;
                seen |= 1 << i;
                visible++;
                require(right.tilt() == 1 && right.pull() == 1 && right.reach() == 1 && right.carry() == 0,
                      "No oscillation during the feed");
                Vector3f origin = right.pulseTransform(t).getTranslation(new Vector3f());
                Vector3f mirror = left.pulseTransform(t).getTranslation(new Vector3f());
                require(origin.isFinite() && mirror.mul(-1, 1, 1).distance(origin) < .00001F, "Mirrored P01 position");
                require(shown <= old + i, "No credit before seating");
            }
            require(visible <= 2, "Bounded P01 draw count");
            for (boolean first : new boolean[]{true, false}) {
                Vector3f a = right.magazineOffset(first);
                Vector3f b = left.magazineOffset(first);
                require(a.distance(b.mul(-1, 1, 1)) < .00001F, "Mirrored magazine path");
                if (visible > 0) {
                    Vector3f contact = right.support(first).sub(a);
                    require(contact.distance(-.025F, (first ? -6.11F : -5.57F) / 16, 3.62F / 16) < .00001F,
                          "Hand stays attached");
                }
            }
        }
        require(returning, "A complete return stroke");
        require(seen == (swap ? 0 : (1 << count) - 1), "Exactly the planned P01s");
        require(shown == (swap ? count : old + count), "Final preview matches the plan");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
