package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.math.Axis;
import java.util.UUID;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** First-person grip offsets and the shared reload hand displacement, in rifle model blocks. */
final class MekaRifleHoldGeometry {

    /** Authoring units per block of the model space. */
    private static final float UNITS_PER_BLOCK = 16F;
    /**
     * Rotation about {@code +X} that maps the rifle's own {@code -Z} forward onto the player's {@code -Y}: the rifle is held
     * along the arm, muzzle first. A negative X rotation sends {@code -Z -> -Y} and {@code -Y -> +Z} (back toward the shooter),
     * which is the frame the arms below are authored in.
     */
    private static final float RIFLE_ROTATION_X = -90F;
    /** Handedness mirror of the rifle frame: {@code +X} is the trigger side for a right trigger hand. */
    private static final float GRIP_HANDEDNESS = -1F;

    /** Authored {@code support_grip} anchor {@code (0,-1.4,-10)}, in authoring units, relative to the rifle's own frame. */
    private static final float SUPPORT_GRIP_Y = -1.4F;
    private static final float SUPPORT_GRIP_Z = -10F;
    /** How far forward of the authored {@code support_grip} the hand actually closes around the fore-grip, in model blocks. */
    private static final float SUPPORT_FORWARD = 0.5F;
    /** How far toward the trigger side the support hand wraps around the fore-grip, in model blocks. */
    private static final float SUPPORT_ACROSS = 0.06F;
    /** How far below the rifle axis the support hand hangs, in model blocks. */
    private static final float SUPPORT_DROP = 0.2F;

    private MekaRifleHoldGeometry() {
    }

    // ------------------------------------------------------------------ rifle frame

    static Quaternionf rifleRotation() {
        return Axis.XP.rotationDegrees(RIFLE_ROTATION_X);
    }

    /** {@return the rifle frame's own handedness mirror, {@code -1} when the trigger arm is the left one} */
    static float handedness(int side) {
        return side * GRIP_HANDEDNESS;
    }

    /**
     * {@return the given rifle-frame vector expressed in the view/model frame of the given trigger arm}
     *
     * @param rifleFrame point or direction in the rifle's own frame, in model blocks
     * @param side       {@code +1} when the trigger arm is the right arm, {@code -1} otherwise
     */
    static Vector3f toViewSpace(Vector3f rifleFrame, int side) {
        return new Vector3f(rifleFrame).mul(handedness(side), 1F, 1F);
    }

    // ------------------------------------------------------------------ support hand

    /**
     * {@return the neutral support-hand anchor of the hold, in the <em>view/model</em> frame of a right trigger arm}
     *
     * <p>It combines the contract's {@code support_grip} anchor with the small offsets that put a native player hand around it
     * (forward along the barrel, across toward the trigger side, a little below the bore). The frame is deliberately the
     * right-trigger-arm variant: every consumer applies {@link #handedness(int)} once when it converts to its own arm, so no
     * caller can double-mirror the anchor.
     */
    static Vector3f supportAnchor() {
        return new Vector3f(
              SUPPORT_ACROSS * GRIP_HANDEDNESS,
              SUPPORT_GRIP_Y / UNITS_PER_BLOCK - SUPPORT_DROP,
              SUPPORT_GRIP_Z / UNITS_PER_BLOCK - SUPPORT_FORWARD);
    }

    /**
     * {@return the support-arm blend of the current hold, in model blocks, relative to the neutral fore-grip anchor}
     *
     * <p>Outside a reload this is zero, so the arm is exactly the neutral two-handed hold. During a reload it is the
     * {@link MekaRifleReloadTrajectory.Sample#hand() hand displacement} of the attachment being swapped, so the hand follows the
     * same curve as the part it carries and returns to the anchor with it.
     *
     * @param reload  the shared trajectory sample, or {@code null} when nothing is being reloaded
     * @param stack   the rifle being held
     * @param shooter the shooter whose authoritative reload state applies, when no sample was supplied
     */
    static Vector3f supportDisplacement(@Nullable MekaRifleReloadTrajectory.Sample reload, ItemStack stack,
                                        @Nullable UUID shooter) {
        MekaRifleReloadTrajectory.Sample sample = reload != null
              ? reload
              : MekaRifleReloadTrajectory.sample(shooter, stack);
        if (sample == null || sample.amount() <= 0F) {
            return new Vector3f();
        }
        return new Vector3f(sample.hand());
    }
}
