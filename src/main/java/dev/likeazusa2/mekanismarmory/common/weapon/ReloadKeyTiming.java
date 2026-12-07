package dev.likeazusa2.mekanismarmory.common.weapon;

/** Reload hold duration measured in client ticks, independent of render and key-repeat rates. */
public final class ReloadKeyTiming {
    public static final int RADIAL_HOLD_TICKS = 10;
    private ReloadKeyTiming() { }
    public static boolean opensRadial(long pressedAtTick, long currentTick) { return currentTick - pressedAtTick >= RADIAL_HOLD_TICKS; }

    /** One action per physical press. Invalid context latches until an observed release in a valid context. */
    public static final class PressLatch {
        private boolean wasDown;
        private boolean releaseRequired;
        private long pressedAtTick;

        public boolean sample(boolean down, boolean validContext) {
            return sample(down, validContext, 0);
        }

        public boolean sample(boolean down, boolean validContext, long currentTick) {
            if (!validContext) releaseRequired = true;
            boolean pressed = validContext && down && !wasDown && !releaseRequired;
            if (pressed) pressedAtTick = currentTick;
            if (validContext && !down) releaseRequired = false;
            wasDown = down;
            return pressed;
        }

        public boolean opensRadial(long currentTick) {
            return ReloadKeyTiming.opensRadial(pressedAtTick, currentTick);
        }

        public void reset(boolean down) {
            wasDown = down;
            releaseRequired = down;
        }
    }
}
