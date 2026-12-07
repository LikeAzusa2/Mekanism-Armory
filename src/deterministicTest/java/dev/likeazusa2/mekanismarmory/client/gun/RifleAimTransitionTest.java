package dev.likeazusa2.mekanismarmory.client.gun;

/** Continuous entry, exit and reversal at different render rates. */
public final class RifleAimTransitionTest {
    private static int assertions;

    public static void run() {
        for (int fps : new int[]{20, 30, 60, 144, 360}) {
            RifleAim.Transition transition = new RifleAim.Transition(100);
            check(transition.sample(100, true) == 0, "Entering starts at the existing hip pose");
            float previous = 0;
            for (int frame = 0; frame <= fps; frame++) {
                double ticks = frame * 20D / fps;
                float value = transition.sample(100 + ticks, true);
                float raw = (float) Math.min(1, ticks / 5);
                float expected = raw * raw * (3 - 2 * raw);
                check(Math.abs(value - expected) < 2E-6F, "Blend depends on elapsed ticks, not rendered frame count");
                check(value >= previous && value >= 0 && value <= 1, "Entry is bounded and monotone");
                check(value == transition.sample(100 + ticks, true), "Repeated reads in one frame cannot advance animation");
                previous = value;
            }
            check(transition.sample(120, false) == 1, "Exit starts at the existing aimed pose");
            previous = 1;
            for (int frame = 0; frame <= fps; frame++) {
                double ticks = frame * 20D / fps;
                float value = transition.sample(120 + ticks, false);
                check(value <= previous && value >= 0 && value <= 1, "Exit is bounded and monotone");
                previous = value;
            }
            check(previous == 0, "Exit reaches the exact original hip pose");
        }
        for (double at : new double[]{.01, .5, 1, 2.5, 4.99}) {
            RifleAim.Transition transition = new RifleAim.Transition(0);
            transition.sample(0, true);
            float before = transition.sample(at, true);
            check(before > 0 && before < 1, "Partial ADS has a real intermediate pose");
            check(before == transition.sample(at, false), "Releasing mid-entry cannot snap");
            float retreat = transition.sample(at + .005, false);
            check(retreat <= before, "Release immediately reverses direction");
            check(retreat == transition.sample(at + .005, true), "Re-entering mid-exit cannot snap");
            check(transition.sample(at + 6, true) == 1, "Reversed entry still reaches exact ADS");
        }
        System.out.println("PASS rifle ADS transition: " + assertions + " continuity and frame-rate assertions");
    }

    private static void check(boolean ok, String description) {
        assertions++;
        if (!ok) throw new AssertionError(description);
    }
}
