package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.block.model.ItemTransform;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

/**
 * Corrected hip-fire (non-ADS) first-person pose of the Meka-Rifle.
 *
 * <h2>Why this exists</h2>
 * The vanilla first-person baseline ({@code translate(side*0.56, -0.52 + equip*-0.6, -0.72)} followed by the authored
 * {@code display} transform) puts this large rifle almost entirely below and to the right of the screen: the authored
 * first-person translation {@code (3.6,-2.8,-3.2)} at scale {@code 0.68} pushes the grip far off the lower-right corner, so the
 * weapon is barely visible and no arm can plausibly reach it. This class replaces that baseline with an explicit, deliberate
 * hip-fire framing authored directly in view space, exactly like {@link MekaRifleAdsPose} does for the sights.
 *
 * <h2>Matrix order (identical shape to ADS)</h2>
 * <ol>
 *     <li>the deliberate hip-fire pose in view space: the authored first-person scale {@value #SCALE}, the grip moved to a
 *         lower, trigger-side point in front of the eye, and the rifle pointing straight down the view {@code -Z};</li>
 *     <li>the rifle's own recoil / reload motion, in the rifle's model space (before the scale, before the display inverse);</li>
 *     <li>the inverse of the native first-person display matrix.</li>
 * </ol>
 * The native renderer then applies that same display matrix (and the {@code -[0.5,0.5,0.5]} custom-renderer shift) before the
 * BEWLR draws the parts, so the last two factors cancel: the rendered result is exactly step 1 plus step 2. The rifle model's
 * own axes are already {@code -Z} forward and {@code +Y} up, so with no extra rotation the rifle simply points down the view
 * forward axis, upright - which is exactly how a hip-fired rifle reads. ADS is untouched: it keeps its own centred pose.
 *
 * <h2>Handedness</h2>
 * The pose itself carries a {@code side} term only in its translation, so the grip sits on the trigger side for a right- and a
 * left-arm player alike. The rotation and scale are mirrored consistently because the display inverse is resolved per hand with
 * the native mirroring included ({@link ItemTransform#apply(boolean, PoseStack)} mirrors translation X and rotation Y/Z), so the
 * rifle is never double-mirrored.
 */
final class MekaRifleHipPose {

    /** Authored first-person display scale of the rifle ({@code render_contract.json} display scale). */
    private static final float SCALE = 0.68F;
    /** View-space X of the grip on the trigger side, in blocks. */
    private static final float GRIP_X = 0.26F;
    /** View-space Y of the grip: below the eye so the rifle sits in the lower part of the screen. */
    private static final float GRIP_Y = -0.40F;
    /**
     * Fixed eye-to-grip distance for hip fire. At this depth the scaled muzzle sits ~{@code 1.62} blocks and the rear sight
     * ~{@code 0.46} blocks in front of the eye, so the whole rifle is comfortably in front of the near plane and visible.
     */
    private static final float GRIP_Z = -0.58F;

    private MekaRifleHipPose() {
    }

    /**
     * Applies the complete hip-fire pose for the given arm.
     *
     * @param poseStack pose stack at the first-person hand transform hook
     * @param player    the local player being rendered
     * @param stack     the rifle stack actually being rendered, so the baked model resolved here is the one the item renderer
     *                  will use
     * @param side      {@code +1} when the trigger arm is the right arm, {@code -1} otherwise
     * @param leftHand  {@code true} for the left arm; the same flag the native item renderer passes to
     *                  {@link ItemTransform#apply(boolean, PoseStack)}
     */
    static void apply(PoseStack poseStack, LocalPlayer player, ItemStack stack, int side, boolean leftHand) {
        apply(poseStack, player, stack, side, leftHand, 0);
    }

    /** Blend only the authored hold; recoil, moving attachments and the exact display inverse remain shared. */
    static void apply(PoseStack poseStack, LocalPlayer player, ItemStack stack, int side, boolean leftHand, float ads) {
        poseStack.translate(side * GRIP_X * (1 - ads), Mth.lerp(ads, GRIP_Y, MekaRifleAdsPose.AIM_OFFSET_Y),
              Mth.lerp(ads, GRIP_Z, MekaRifleAdsPose.GRIP_DEPTH));
        if (GunClientState.isReloading()) {
            float lift = Mth.sin(GunClientState.reloadProgress() * Mth.PI) * (1 - ads);
            poseStack.translate(-side * 0.15F * lift, 0.53F * lift, -0.44F * lift);
            poseStack.mulPose(Axis.YP.rotationDegrees(side * 32F * lift));
        }
        poseStack.scale(SCALE, SCALE, SCALE);
        //2. Recoil/reload in the rifle's own model space, pivoting at the grip and unscaled, exactly like the BEWLR animates its
        //   parts. At neutral it is identity, so it cannot bias the settled hip pose.
        MekaRifleAdsPose.applyMotion(poseStack);
        //3. Cancel the native display transform the item renderer applies next; in exact arithmetic this factor and the native
        //   one are one identity, leaving steps 1-2 as the rendered pose.
        poseStack.mulPose(displayInverse(player, stack, leftHand));
    }

    /**
     * {@return the inverse of the exact matrix the native item renderer will apply for this context}.
     *
     * <p>Resolved through the very hook the native {@code ItemRenderer} calls before the BEWLR
     * ({@code BakedModel.applyTransform}), so the inverse stays in step with the native matrix for every arm and every
     * model/resource change; nothing is re-derived from authored numbers here.
     */
    private static Matrix4f displayInverse(LocalPlayer player, ItemStack stack, boolean leftHand) {
        ItemDisplayContext context = leftHand
              ? ItemDisplayContext.FIRST_PERSON_LEFT_HAND
              : ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
        BakedModel model = Minecraft.getInstance().getItemRenderer()
              //Same stack, level, entity and seed the native first-person render call uses, so overrides resolve identically.
              .getModel(stack, player.level(), player, player.getId() + context.ordinal());
        PoseStack nativeDisplay = new PoseStack();
        model.applyTransform(context, nativeDisplay, leftHand);
        return new Matrix4f(nativeDisplay.last().pose()).invert();
    }
}
