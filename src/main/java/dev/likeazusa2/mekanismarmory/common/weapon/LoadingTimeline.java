package dev.likeazusa2.mekanismarmory.common.weapon;

/** Shared presentation timing: withdraw, hold and insert each quoted round, then reinsert the magazine. */
public final class LoadingTimeline {
    private LoadingTimeline() { }
    public static float poseProgress(double elapsed, int total, int count, int base, int step) {
        double out = base / 2D, loadEnd = out + step * count;
        if (elapsed < out) return (float) Math.clamp(elapsed / out * .5, 0, .5);
        if (elapsed <= loadEnd) return .5F;
        return (float) Math.clamp(.5 + .5 * (elapsed - loadEnd) / Math.max(1, total - loadEnd), .5, 1);
    }
    public static int inserted(double elapsed, int count, int base, int step) {
        return (int) Math.clamp(Math.floor((elapsed - base / 2D) / step), 0, count);
    }
    public static float roundProgress(double elapsed, int count, int base, int step) {
        double time = elapsed - base / 2D;
        return time < 0 || time >= step * count ? -1 : (float) ((time % step) / step);
    }
}
