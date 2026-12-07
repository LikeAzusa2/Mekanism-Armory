package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import java.util.UUID;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

/**
 * The single shared reload trajectory of the Meka-Rifle: every reload-driven visual displacement of this weapon, in both
 * first and third person, for the rifle's own animated part and for the player's support arm, is produced by this class.
 *
 * <h2>One source, not two</h2>
 * A reload is visually one motion: the current attachment (magazine, radiation canister or acid canister) travels from its
 * seat out of the rifle, is swapped, and travels back in while the support hand rides along the very same path. Authoring that
 * twice - once as a part offset and once as an arm offset - is exactly how the two drift apart, so the curve is defined once
 * here, per attachment, and both consumers sample it:
 * <ul>
 *     <li>{@link MekaRifleBewlr} applies it to the animated attachment part (and to nothing else);</li>
 *     <li>{@link MekaRifleFirstPersonArms} and {@link MekaRifleArmPose} make the support arm follow the
 *         {@link Sample#hand() sampled hand displacement} of the same sample, in first and third person, so the hand travels the
 *         same path as the attachment it is carrying - from the fore-grip, out to the attachment, and back.</li>
 * </ul>
 *
 * <h2>Space</h2>
 * All distances are authored in model space: the rifle's own space with its origin at the primary grip, one authoring unit is
 * {@code 1/16} block, {@code +Y} is up and {@code -Z} is forward - exactly the convention in which
 * {@code art/models/meka_rifle/render_contract.json} lists its anchors and reload offsets. A sample carries both the
 * attachment displacement and the already-derived hand point, so neither consumer re-derives geometry.
 *
 * <h2>Authority and cancellation</h2>
 * Nothing here predicts a reload. Progress comes from {@link GunClientState}, i.e. from the server-confirmed reload payload of
 * the exact shooter, interpolated from its receipt time. When the server reports the reload as ended, or when a cancellation
 * (death, mode or slot change, swap) makes that state disappear, the sample becomes {@code null} in the very next render and
 * every rider is drawn in its authored neutral pose again. No stored pose, no latch and no "assume finished" timer exist, so a
 * cancelled reload cannot leave an arm or an attachment behind.
 */
final class MekaRifleReloadTrajectory {

    /** Authoring units per block of the model space. */
    private static final float UNITS_PER_BLOCK = 16F;
    /** Authored magazine removal offset: straight down and a touch back. */
    private static final Vector3f MAGAZINE_RETURN = new Vector3f(0F, -8F, 1F);
    /** Authored radiation canister reload offset, {@code [-5,-2,0]}: its outboard side is {@code -X}. */
    private static final Vector3f RADIATION_RETURN = new Vector3f(-5F, -2F, 0F);
    /** Authored acid canister reload offset, {@code [5,-2,0]}: its outboard side is {@code +X}. */
    private static final Vector3f ACID_RETURN = new Vector3f(5F, -2F, 0F);
    /** Extra travel along the removal axis at the furthest point, in authoring units. */
    private static final float OUT_CLEARANCE = 2.5F;
    /** Axial spin of the detached attachment (and of the hand carrying it) at the furthest point, in degrees. */
    private static final float OUT_SPIN_DEGREES = 14F;
    /** Relaxed seating pulse: the attachment drifts a little further out and back in, so the motion reads as a swap. */
    private static final float SEAT_PULSE = 0.10F;

    /** Precomputed unit-length removal axes and directions of every attachment. */
    private static final Vector3f MAGAZINE_AXIS = axis(MAGAZINE_RETURN);
    private static final Vector3f RADIATION_AXIS = axis(RADIATION_RETURN);
    private static final Vector3f ACID_AXIS = axis(ACID_RETURN);

    private MekaRifleReloadTrajectory() {
    }

    /**
     * One accepted sample of the shared reload curve, in model blocks.
     *
     * @param progress normalised reload progress, {@code 0..1}
     * @param amount   amplitude of the displacement, {@code 0} at both ends and {@code 1} at the furthest point
     * @param offset   displacement of the attachment from its seat
     * @param spin     axial spin of the detached attachment about its removal axis, in radians
     * @param axis     unit removal axis (the direction the attachment is pulled out along)
     * @param hand     displacement the support hand should make from the neutral fore-grip anchor for this very sample, so the
     *                 hand is on the fore-grip at both ends of the reload and on the attachment at the furthest point
     * @param slot     the loaded slot this reload moves: {@link GunState#MAGAZINE}, {@link GunState#RADIATION_CANISTER} or
     *                 {@link GunState#ACID_CANISTER}
     */
    record Sample(float progress, float amount, Vector3f offset, float spin, Vector3f axis, Vector3f hand, int slot) {
    }

    /**
     * Samples the reload trajectory of the given shooter.
     *
     * @param shooter single shooter UUID, or {@code null} when there is none
     * @param stack   the rifle stack actually being rendered; its effective {@link GunState#getMode(ItemStack) mode} selects the
     *                attachment, exactly like the reload itself does server side
     * @return the sample, or {@code null} when that shooter has no visibly in-progress reload
     */
    @Nullable
    static Sample sample(@Nullable UUID shooter, ItemStack stack) {
        if (shooter == null) {
            return null;
        }
        if (!GunClientState.isReloadingFor(shooter)) {
            return null;
        }
        float progress = GunClientState.reloadProgressFor(shooter);
        var kind = GunClientState.reloadKindFor(shooter);
        if (kind == dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind.LOOSE || kind == dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind.FILL_SWAP) {
            if (GunClientState.reloadModeFor(shooter) != GunState.getMode(stack)) return null;
            progress = dev.likeazusa2.mekanismarmory.common.weapon.LoadingTimeline.poseProgress(GunClientState.reloadElapsedFor(shooter),
                  GunClientState.reloadTotalFor(shooter), GunClientState.plannedRoundsFor(shooter), 16, 2);
        }
        if (progress <= 0F || progress >= 1F) {
            //Outside the reload window every rider is neutral; a reload that has been reported as ended contributes nothing.
            return null;
        }
        return sample(GunState.getMode(stack), progress);
    }

    /** Pure curve evaluation, also used by the isolated visual contract check. */
    @Nullable
    static Sample sample(GunMode mode, float progress) {
        if (!Float.isFinite(progress) || progress <= 0F || progress >= 1F) {
            return null;
        }
        int slot = slotFor(mode);
        if (slot < 0) {
            return null;
        }
        Vector3f returnVector = switch (slot) {
            case GunState.RADIATION_CANISTER -> RADIATION_RETURN;
            case GunState.ACID_CANISTER -> ACID_RETURN;
            default -> MAGAZINE_RETURN;
        };
        Vector3f axis = switch (slot) {
            case GunState.RADIATION_CANISTER -> RADIATION_AXIS;
            case GunState.ACID_CANISTER -> ACID_AXIS;
            default -> MAGAZINE_AXIS;
        };
        //Raised-cosine over the whole reload: 0 at the seat, 1 at the furthest point, 0 again when the attachment is seated.
        float amount = (1F - Mth.cos(progress * 2F * (float) Math.PI)) * 0.5F;
        //A short seating pulse on the way out is folded into the same axis, never into a second independent path.
        //Fade the pulse with the removal amplitude too: otherwise its negative, linear tail exceeds the
        //quadratic return near progress=1 and briefly pushes the attachment through its seated position.
        float pulse = SEAT_PULSE * Mth.sin(progress * 2F * (float) Math.PI) * amount * (1F - amount);

        float distance = (returnVector.length() + OUT_CLEARANCE) * amount / UNITS_PER_BLOCK;
        Vector3f offset = new Vector3f(axis).mul(distance);
        //The seating pulse rides that very axis, so the attachment never leaves the one path. JOML exposes no
        //addScaled(Vector3f,float) here; fma is its fused multiply-add, i.e. offset += (pulse / 16) * axis.
        offset.fma(pulse / UNITS_PER_BLOCK, axis);

        float spin = amount * OUT_SPIN_DEGREES * (float) (Math.PI / 180.0D);
        return new Sample(progress, amount, offset, spin, axis, handPoint(slot, offset), slot);
    }

    /**
     * {@return the loaded slot whose attachment a reload in this mode moves, or {@code -1} when the mode reloads nothing}
     *
     * <p>This mirrors the reload rule of the weapon: the three kinetic modes move the magazine, {@code RADIATION} the radiation
     * canister, {@code ACID} the acid canister, and the built-in {@code LASER} has nothing to swap.
     *
     * @param mode effective firing mode
     */
    static int slotFor(@Nullable GunMode mode) {
        if (mode == null) {
            return -1;
        }
        switch (mode) {
            case NORMAL, ARMOR_PIERCING, EXPLOSIVE -> {
                return GunState.MAGAZINE;
            }
            case RADIATION -> {
                return GunState.RADIATION_CANISTER;
            }
            case ACID -> {
                return GunState.ACID_CANISTER;
            }
            default -> {
                return -1;
            }
        }
    }

    /**
     * {@return the point in model space the support hand reaches while the given attachment is displaced}
     *
     * <p>The seat anchors of {@code render_contract.json} are {@code magazine (0,-0.5,-4.8)}, {@code radiation_canister
     * (-2.72,1.5,-6.1)} and {@code acid_canister (2.72,1.5,-6.1)} in authoring units. The returned point is the attachment's own
     * seat <em>relative to the neutral fore-grip anchor</em>, plus the exact {@code offset} the attachment part is drawn with.
     * That makes the curve a displacement from the hands-free hold: {@code 0} at both ends of the reload (hand on the fore-grip)
     * and the full attachment position at the furthest point (hand on the magazine / canister). Authoring it relative to the
     * anchor is what lets one sample drive both the part and the hand without a second set of constants.
     */
    private static Vector3f handPoint(int slot, Vector3f offset) {
        float x;
        float y;
        float z;
        switch (slot) {
            case GunState.RADIATION_CANISTER -> {
                x = -2.72F;
                y = 1.5F;
                z = -6.1F;
            }
            case GunState.ACID_CANISTER -> {
                x = 2.72F;
                y = 1.5F;
                z = -6.1F;
            }
            default -> {
                x = 0F;
                y = -0.5F;
                z = -4.8F;
            }
        }
        //Seat anchor relative to the neutral support anchor, so the hand travels the attachment's displacement from the fore-grip.
        Vector3f anchor = MekaRifleHoldGeometry.supportAnchor();
        return new Vector3f(
              (x / UNITS_PER_BLOCK) - anchor.x + offset.x,
              (y / UNITS_PER_BLOCK) - anchor.y + offset.y - (slot == GunState.MAGAZINE ? 3.0F / UNITS_PER_BLOCK : 0F),
              (z / UNITS_PER_BLOCK) - anchor.z + offset.z);
    }

    /** {@return a unit vector of the given authoring-space direction, or {@code +Y} for a degenerate vector} */
    private static Vector3f axis(Vector3f direction) {
        float length = direction.length();
        return length <= 1.0E-6F ? new Vector3f(0F, 1F, 0F) : new Vector3f(direction).div(length);
    }
}
