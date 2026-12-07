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
 * Exact aim-down-sights (ADS) first-person pose of the Meka-Rifle: the only place where the matrix order of the ADS
 * pipeline is defined.
 *
 * <h2>Why a matrix and not eyeballed constants</h2>
 * The rifle's authored {@code display} transforms are applied <em>by the native item renderer</em> after this hand pose, for
 * both hands, and {@link ItemTransform#apply(boolean, PoseStack)} mirrors the translation X and the rotation Y/Z for the left
 * hand. With the current assets ({@code firstperson_righthand} yaw -45 deg, {@code firstperson_lefthand} yaw +45 deg) the
 * native mirroring therefore makes both effective first-person yaws -45 deg, so no fixed "arm side times 45" correction can
 * be right for both hands, and a hand-tuned offset cannot cancel a rotated translation either. This class composes the
 * inverse of the <em>actual</em> baked display matrix instead, so translation, rotation, mirroring and scale cancel together
 * and the resulting view-space pose is exactly the deliberate one described below.
 *
 * <h2>Pipeline order (this method adds transforms to the given pose stack)</h2>
 * <ol>
 *     <li>the deliberate sight-centred aim pose, authored in view space: the authored first-person scale
 *         {@value #SCALE}, the sight height moved onto the view axis (X=0, Y=0) and a fixed grip depth;</li>
 *     <li>the rifle's own recoil / reload motion, in the rifle's model space (before the scale, before the display inverse);</li>
 *     <li>the inverse of the native first-person display matrix.</li>
 * </ol>
 * The native renderer then applies that same display matrix (and the {@code -[0.5,0.5,0.5]} custom-renderer shift) before the
 * BEWLR draws the parts, so the last two factors cancel in ADS only: the rendered result is exactly step 1 plus step 2.
 * Outside ADS nothing here runs and every authored GUI/ground/third-person transform is untouched.
 *
 * <h2>Coordinate facts this depends on</h2>
 * The baked part models carry the OBJ {@code +[0.5,0.5,0.5]} translation and the item renderer subtracts the same amount, so
 * in the pose space the BEWLR draws in, one authoring unit is {@code 1/16} block and the primary grip (the authoring origin)
 * is at the origin. The sight anchors of {@code render_contract.json} are therefore at {@code (0, 5.8/16, 2.2/16)} (rear) and
 * {@code (0, 5.8/16, -11.5/16)} (front) blocks, both with model X=0 and the same height, and the rifle points along -Z.
 *
 * <p>The pose-stack frame handed to the item extension is the first-person hand frame, which is the eye frame plus the native
 * small view-bob rotation the whole hand shares; that native term is not part of the hand or display chain and is left
 * untouched.
 */
final class MekaRifleAdsPose {

    /** Authored first-person display scale of the rifle ({@code render_contract.json} display scale). */
    private static final float SCALE = 0.68F;
    /**
     * Height of both sight anchors above the grip, in blocks: 5.8 authoring units at 16 units per block. The anchors are at
     * model X=0, so centring them horizontally needs no X offset at all.
     */
    private static final float SIGHT_HEIGHT_BLOCKS = 5.8F / 16F;
    /**
     * Fixed eye-to-grip distance while aiming. At this depth the scaled rear sight sits ~{@code 0.56} blocks and the muzzle
     * ~{@code 1.72} blocks in front of the eye: comfortably in front of the near plane and fully visible.
     */
    static final float GRIP_DEPTH = -0.65F;
    /** View-space Y offset of the model origin that puts both scaled sight anchors on the view centre line (Y=0). */
    static final float AIM_OFFSET_Y = -SIGHT_HEIGHT_BLOCKS * SCALE;

    private MekaRifleAdsPose() {
    }

    /**
     * Applies the complete ADS pose for the given arm.
     *
     * @param poseStack pose stack at the first-person hand transform hook
     * @param player    the local player being rendered
     * @param stack     the rifle stack actually being rendered, so the baked model resolved here is the one the item renderer
     *                  will use
     * @param leftHand  {@code true} for the left arm; the same flag the native item renderer passes to
     *                  {@link ItemTransform#apply(boolean, PoseStack)}
     */
    static void apply(PoseStack poseStack, LocalPlayer player, ItemStack stack, boolean leftHand) {
        //1. Sight-centred aim pose in view space: authored scale, sight line on the view axis, grip at a fixed depth.
        poseStack.translate(0F, AIM_OFFSET_Y, GRIP_DEPTH);
        poseStack.scale(SCALE, SCALE, SCALE);
        //2. Recoil/reload in the rifle's own model space, i.e. pivoting at the grip and unscaled, exactly like the BEWLR
        //   animates its parts. Placed here it is composed with the pose, never sandwiched between an inverse and a display.
        applyMotion(poseStack);
        //3. Cancel the native display transform that the item renderer applies next; in exact arithmetic this factor and the
        //   native one are one identity, leaving steps 1-2 as the rendered pose.
        poseStack.mulPose(displayInverse(player, stack, leftHand));
    }

    /**
     * Applies the rifle's restrained recoil and reload motion in the current model/hand space. Shared with the hip-fire pose
     * so both ADS and non-ADS keep exactly the same authored amounts.
     */
    static void applyMotion(PoseStack poseStack) {
        float recoil = GunClientState.recoil();
        if (recoil > 0F) {
            //A short kick toward the player (+Z, forward is -Z) with the muzzle rising (+X raises the muzzle in model space).
            float kick = Mth.clamp(recoil, 0F, 1F);
            poseStack.translate(0F, 0.01F * kick, 0.05F * kick);
            poseStack.mulPose(Axis.XP.rotationDegrees(4F * kick));
        }
        if (GunClientState.isReloading()) {
            //A dip while the current part is swapped out and back in: down and slightly back, muzzle tilting down (-X).
            float dip = Mth.sin(GunClientState.reloadProgress() * (float) Math.PI);
            if (dip > 0F) {
                poseStack.translate(0F, -0.06F * dip, 0.02F * dip);
                poseStack.mulPose(Axis.XP.rotationDegrees(-10F * dip));
            }
        }
    }

    /**
     * {@return the inverse of the exact matrix the native item renderer will apply for this context}.
     *
     * <p>The matrix is produced by the very hook the native {@code ItemRenderer} calls before the BEWLR
     * ({@code ClientHooks.handleCameraTransforms} -> {@code BakedModel.applyTransform}), which resolves the baked model's
     * first-person {@link ItemTransform} and runs {@link ItemTransform#apply(boolean, PoseStack)} on it. That is what mirrors
     * the translation X and the rotation Y/Z for the left hand, so using the hook itself keeps the inverse in step with the
     * native matrix for every arm and every model/resource change; nothing is re-derived from authored numbers here.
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
