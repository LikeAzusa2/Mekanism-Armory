package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.client.weapon.ThirdPersonWeaponPose;
import org.joml.Vector3f;

/** Continuous entry, exit and reversal at different render rates. */
public final class RifleAimTransitionTest {
    private static int assertions;

    public static void run() {
        drawPose();
        thirdPersonAimFollowsView();
        magazineReloadVariants();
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

    private static void thirdPersonAimFollowsView() {
        for (float yaw : new float[]{-3.14F, -1.57F, 0, 1.57F, 3.14F})
            for (float pitch : new float[]{-1.57F, 0, 1.57F})
                for (float recoil : new float[]{0, .5F, 1F}) {
                    float expectedPitch = pitch - Math.min(recoil, 1F) * .14F;
                    Vector3f expected = ThirdPersonWeaponPose.rotation(yaw, expectedPitch)
                          .transform(new Vector3f(0, 0, -1));
                    Vector3f actual = MekaRifleArmPose.thirdPersonAimRotation(yaw, pitch, recoil)
                          .transform(new Vector3f(0, 0, -1));
                    check(actual.distance(expected) < 1E-6F,
                          "Third-person rifle orientation follows the native head/view input without a neutral offset");
                }
    }

    private static void magazineReloadVariants() {
        for (int old : new int[]{0, 30, 60}) for (int destination : new int[]{30, 60}) {
            for (float progress : new float[]{0, .1F, Math.nextDown(.5F)}) {
                check(dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(old, destination, progress) == old,
                      "Withdrawn shell is the original physical variant, including an initially absent shell");
            }
            for (float progress : new float[]{.5F, Math.nextUp(.5F), .9F, 1}) {
                check(dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(old, destination, progress) == destination,
                      "Destination appears at the exact detached midpoint and remains through insertion");
            }
            check(dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(old, 0, .9F) == old, "Cancel clears the quote and restores the old shell immediately");
            check(dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(destination, 0, 0) == destination, "Success renders the newly synchronized loaded shell");
            for (boolean fillSwap : new boolean[]{false, true}) {
                int duration = 16 + 2 * destination + (fillSwap ? 20 : 0);
                for (double elapsed : new double[]{0, 7.999, 8, 8 + destination, 8 + 2 * destination, duration - .001}) {
                    float progress = dev.likeazusa2.mekanismarmory.common.weapon.LoadingTimeline.poseProgress(elapsed, duration, destination, 16, 2);
                    check(dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(old, destination, progress) == (elapsed < 8 ? old : destination),
                          "Loose and fill-swap use the shared trajectory midpoint, including its loading hold");
                }
            }
            for (dev.likeazusa2.mekanismarmory.common.gun.GunMode mode : new dev.likeazusa2.mekanismarmory.common.gun.GunMode[]{
                  dev.likeazusa2.mekanismarmory.common.gun.GunMode.NORMAL,
                  dev.likeazusa2.mekanismarmory.common.gun.GunMode.ARMOR_PIERCING,
                  dev.likeazusa2.mekanismarmory.common.gun.GunMode.EXPLOSIVE}) {
                var before = MekaRifleReloadTrajectory.sample(mode, Math.nextDown(.5F));
                var midpoint = MekaRifleReloadTrajectory.sample(mode, .5F);
                check(before != null && midpoint != null && midpoint.amount() == 1, "All kinetic modes reach the exact shared detached point");
                check(dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(old, destination, before.progress()) == old
                      && dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(old, destination, midpoint.progress()) == destination,
                      "First-person and sampled third-person geometry use the same boundary");
            }
        }
        check(dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.renderedMagazineCapacity(0, 0, 0) == 0, "Absent magazine stays absent outside a destination insertion");
    }

    private static void drawPose() {
        for (int frame = 0; frame <= 160; frame++) {
            float progress = frame / 160F;
            var right = new com.mojang.blaze3d.vertex.PoseStack();
            var left = new com.mojang.blaze3d.vertex.PoseStack();
            RifleDrawPose.apply(right, 1, progress, 0);
            RifleDrawPose.apply(left, -1, progress, 0);
            var mirror = new org.joml.Matrix4f().scaling(-1, 1, 1);
            check(new org.joml.Matrix4f(mirror).mul(right.last().pose()).mul(mirror).equals(left.last().pose(), 1E-5F),
                  "The full equip transform mirrors across the view centre");
            var aimed = new com.mojang.blaze3d.vertex.PoseStack();
            RifleDrawPose.apply(aimed, 1, progress, 1);
            check(aimed.last().pose().equals(new org.joml.Matrix4f()), "Full ADS cannot retain a draw offset");
            if (frame == 0) check(right.last().pose().m31() < -0.2F, "Draw starts below the hold");
            if (frame == 115) check(right.last().pose().m31() > 0, "Lift eases through the hold");
            if (frame == 160) check(right.last().pose().equals(new org.joml.Matrix4f()), "Hold has no residual transform");
        }
    }

    private static void check(boolean ok, String description) {
        assertions++;
        if (!ok) throw new AssertionError(description);
    }
}
