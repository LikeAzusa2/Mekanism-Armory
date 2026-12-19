package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.weapon.ThirdPersonWeaponPose;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperPlayerPose;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Third-person rifle mount and native player arm pose, sharing one set of grip points. */
public final class MekaRifleArmPose {
    private static final float RIFLE_SCALE = 0.63F;
    private static final float TRIGGER_REACH = 8.5F / 16F;
    private static final float SUPPORT_REACH = 9F / 16F;

    private MekaRifleArmPose() {
    }

    public static void posePlayerModel(PlayerModel<?> model, AbstractClientPlayer player) {
        ItemStack stack = player.getMainHandItem();
        if (!holdsRifle(player, stack)) {
            return;
        }
        HumanoidArm main = player.getMainArm();
        // Start on the authored foregrip. During reload the shared sample blends toward the moving attachment.
        MekaRifleReloadTrajectory.Sample reload = MekaRifleReloadTrajectory.sample(player.getUUID(), stack);
        float recoil = GunClientState.recoilFor(player.getUUID());
        Quaternionf rotation = rifleRotation(model, player, reload, recoil);
        Vector3f gripOffset = rotation.transform(supportGrip(reload).mul(RIFLE_SCALE));
        float kick = (float) Math.toRadians(MekaRifleBewlr.RECOIL_PITCH_DEGREES * recoil);
        Vector3f forward = new Quaternionf(rotation).transform(new Vector3f(0, (float) Math.sin(kick), -(float) Math.cos(kick)));
        ThirdPersonWeaponPose.turnBody(model, forward);
        Vector3f mount = shoulderMount(model, main, rotation);
        Vector3f supportTarget = new Vector3f(mount).add(gripOffset);
        SniperPlayerPose.poseNativeArms(model, player, mount, supportTarget);
        GunRenderContext.remember(Frame.class, new Frame(model, mount, rotation, recoil, reload));
        ThirdPersonWeaponPose.followBarrel(model, forward);
    }

    /** Renders the main-hand rifle in the mount used by the arm pose, through the normal item renderer. */
    public static boolean drawHeldRifle(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack,
          HumanoidArm hand, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light) {
        if (player.getMainArm() != hand || !holdsRifle(player, stack)) {
            return false;
        }
        Frame frame = GunRenderContext.sample(Frame.class);
        Minecraft mc = Minecraft.getInstance();
        var renderer = mc.getItemRenderer();
        // Override only the third-person scale. Undo the fallback hand-layer rotation and translation,
        // since the mount and both grip targets already use player-model coordinates.
        var display = renderer.getModel(stack, player.level(), player, player.getId() + context.ordinal()).getTransforms().getTransform(context);
        boolean left = hand == HumanoidArm.LEFT;
        float sign = left ? -1F : 1F;
        Quaternionf displayRotation = new Quaternionf().rotationXYZ(
              (float) Math.toRadians(display.rotation.x), sign * (float) Math.toRadians(display.rotation.y),
              sign * (float) Math.toRadians(display.rotation.z));
        pose.pushPose();
        try {
            Vector3f mount = frame != null && frame.model == model ? frame.mount :
                  shoulderMount(model, hand, rifleRotation(model, player));
            pose.translate(mount.x, mount.y, mount.z);
            pose.mulPose(rifleRotation(model, player));
            pose.scale(RIFLE_SCALE / display.scale.x, RIFLE_SCALE / display.scale.y, RIFLE_SCALE / display.scale.z);
            pose.mulPose(displayRotation.invert());
            pose.translate(-sign * display.translation.x, -display.translation.y, -display.translation.z);
            mc.getEntityRenderDispatcher().getItemInHandRenderer().renderItem(player, stack, context, left, pose, buffers, light);
        } finally {
            pose.popPose();
        }
        return true;
    }

    private static Quaternionf rifleRotation(PlayerModel<?> model, AbstractClientPlayer player) {
        Frame frame = GunRenderContext.sample(Frame.class);
        if (frame != null && frame.model == model) return new Quaternionf(frame.rotation);
        return rifleRotation(model, player, MekaRifleReloadTrajectory.sample(player.getUUID(), player.getMainHandItem()),
              GunClientState.recoilFor(player.getUUID()));
    }

    private static Quaternionf rifleRotation(PlayerModel<?> model, AbstractClientPlayer player,
                                            MekaRifleReloadTrajectory.Sample reload, float recoil) {
        // Read vanilla head input once, before followBarrel writes the final rendered head pose. The
        // rifle must use that view-aligned input directly; the old neutral hold offsets are only a
        // first-person display choice and would point the third-person body away from the crosshair.
        Quaternionf rotation = thirdPersonAimRotation(model.head.yRot, model.head.xRot, recoil);
        if (reload != null) {
            Vector3f offset = rotation.transform(supportGrip(reload).mul(RIFLE_SCALE));
            Vector3f shoulders = shoulder(arm(model, player.getMainArm().getOpposite()))
                  .sub(shoulder(arm(model, player.getMainArm())));
            float distance = shoulders.length(), length = offset.length();
            float reach = TRIGGER_REACH + SUPPORT_REACH - .005F;
            if (distance > 0 && length > 0 && shoulders.distance(offset) > reach) {
                float angle = offset.angle(shoulders);
                float limit = (float) Math.acos(Math.clamp(
                      (distance * distance + length * length - reach * reach) / (2F * distance * length), -1F, 1F));
                rotation.premul(new Quaternionf().slerp(new Quaternionf().rotationTo(offset, shoulders), (angle - limit) / angle));
            }
        }
        return rotation;
    }

    /** Return the view-aligned third-person rifle rotation; recoil is the only remaining pitch offset. */
    static Quaternionf thirdPersonAimRotation(float headYaw, float headPitch, float recoil) {
        return ThirdPersonWeaponPose.rotation(headYaw, headPitch - Math.min(recoil, 1F) * .14F);
    }

    record Frame(PlayerModel<?> model, Vector3f mount, Quaternionf rotation, float recoil, MekaRifleReloadTrajectory.Sample reload) { }

    private static Vector3f shoulderMount(PlayerModel<?> model, HumanoidArm main, Quaternionf rotation) {
        // Centre of the rear pad ridge in the approved stock.obj. The stock itself has no recoil/reload transform.
        return ThirdPersonWeaponPose.shoulderMount(ThirdPersonWeaponPose.shoulderContact(model, main),
              new Matrix4f().rotate(rotation).scale(RIFLE_SCALE), new Vector3f(0, .10875F, .759375F));
    }

    private static Vector3f supportGrip(MekaRifleReloadTrajectory.Sample reload) {
        Vector3f grip = new Vector3f(0F, -2.3F / 16F, -10F / 16F);
        if (reload != null) {
            grip.lerp(MekaRifleHoldGeometry.supportAnchor().add(reload.hand()), reload.amount());
        }
        return grip;
    }

    private static boolean holdsRifle(AbstractClientPlayer player, ItemStack stack) {
        return stack.getItem() instanceof MekaRifleItem && player.isAlive() && !player.isSpectator();
    }

    private static Vector3f shoulder(ModelPart arm) {
        return new Vector3f(arm.x / 16F, arm.y / 16F, arm.z / 16F);
    }

    private static ModelPart arm(PlayerModel<?> model, HumanoidArm arm) {
        return arm == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
    }

}
