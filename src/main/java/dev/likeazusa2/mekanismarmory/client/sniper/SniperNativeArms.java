package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponArmArmor;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.joml.Quaternionf;
import org.joml.Quaterniond;
import org.joml.Vector3f;
import org.joml.Vector3d;

/** Shoulder-anchored native rigid arm parts. A vanilla arm has no elbow; only its longitudinal reach is fitted. */
final class SniperNativeArms {
    private static final float HAND_Y = 10F / 16F;
    private static final float ARM_TOP_Y = -2F / 16F;
    private SniperNativeArms() { }

    static Vector3f handLocal(AbstractClientPlayer player, HumanoidArm arm) {
        boolean slim = player.getSkin().model() == net.minecraft.client.resources.PlayerSkin.Model.SLIM;
        return new Vector3f((arm == HumanoidArm.RIGHT ? -1 : 1) * (slim ? 0.5F : 1F) / 16F, HAND_Y, 0);
    }

    static Solution solve(AbstractClientPlayer player, HumanoidArm arm, Vector3f shoulder, Vector3f target) {
        return solveFirstPerson(handLocal(player, arm), shoulder, target);
    }

    static Solution solveThirdPerson(AbstractClientPlayer player, HumanoidArm arm, Vector3f shoulder, Vector3f target, float bodyYaw) {
        return solveAttached(handLocal(player, arm), shoulder, target, bodyYaw);
    }

    static Vector3f thirdPersonHandLocal(Vector3f local, boolean triggerHand) {
        // Both hands contact at the native end, not a point one pixel up the arm.
        return new Vector3f(local.x, HAND_Y, local.z);
    }

    static Solution solveAttached(Vector3f local, Vector3f socket, Vector3f target, float bodyYaw) {
        // Bind the actual upper cap to the torso socket. Scaling around the vanilla pivot
        // instead leaves the cap floating behind the shoulder when the arm points forward.
        Vector3f cap = new Vector3f(local.x, ARM_TOP_Y, 0);
        Solution span = solve(new Vector3f(local).sub(cap), socket, target, bodyYaw);
        Vector3f pivot = new Vector3f(socket).sub(span.rotation.transform(new Vector3f(cap).mul(span.xScale, span.stretch, 1)));
        return new Solution(pivot, span.rotation, span.xScale, span.stretch);
    }

    static Solution solveFirstPerson(Vector3f local, Vector3f guideShoulder, Vector3f target) {
        // A view-model shoulder is an offscreen direction guide, not a reason to stretch
        // native skin or Meka armor. Keep their dimensions and seat the real hand end.
        Vector3d direction = new Vector3d(target).sub(new Vector3d(guideShoulder)).normalize();
        Quaternionf rotation = new Quaternionf(new Quaterniond().rotationTo(new Vector3d(local).normalize(), direction));
        return new Solution(new Vector3f(target).sub(rotation.transform(new Vector3f(local))), rotation, 1, 1);
    }

    static Solution solve(Vector3f local, Vector3f shoulder, Vector3f target, float bodyYaw) {
        Vector3f offset = new Vector3f(target).sub(shoulder);
        float distance = Math.max(offset.length(), 1E-5F);
        // The lateral palm offset belongs to the actual regular/slim arm cube, rather than an assumed central axis.
        float xScale = Math.min(1, distance / Math.max(1E-5F, Math.abs(local.x) * 1.01F));
        float stretch = (float) Math.sqrt(Math.max(0, distance * distance - local.x * local.x * xScale * xScale)) / local.y;
        Vector3f palm = new Vector3f(local.x * xScale, local.y * stretch, 0);
        // Resolve roll in the torso's horizontal frame. A world-space shortest arc changes the
        // arm's axial twist when only the player's yaw changes, despite identical grip contact.
        Vector3d direction = new Vector3d(offset).normalize().rotateY(-bodyYaw);
        Quaternionf rotation = new Quaternionf(new Quaterniond().rotationY(bodyYaw)
              .mul(new Quaterniond().rotationTo(new Vector3d(palm).normalize(), direction)));
        return new Solution(new Vector3f(shoulder), rotation, xScale, stretch);
    }

    static void apply(ModelPart arm, Solution solution) {
        arm.setPos(solution.shoulder.x * 16, solution.shoulder.y * 16, solution.shoulder.z * 16);
        Quaterniond q = new Quaterniond(solution.rotation).normalize();
        // ModelPart reconstructs Rz * Ry * Rx. Preserve all three axes at +/-90 degrees,
        // rather than extracting an unstable asin from single-precision products.
        double r00 = 1 - 2 * (q.y * q.y + q.z * q.z), r10 = 2 * (q.x * q.y + q.w * q.z);
        double cosY = Math.hypot(r00, r10);
        arm.xRot = cosY > 1E-7 ? (float) Math.atan2(2 * (q.y * q.z + q.w * q.x), 1 - 2 * (q.x * q.x + q.y * q.y)) : 0;
        arm.yRot = (float) Math.atan2(2 * (q.w * q.y - q.x * q.z), cosY);
        arm.zRot = (float) (cosY > 1E-7 ? Math.atan2(r10, r00)
              : Math.atan2(-2 * (q.x * q.y - q.w * q.z), 1 - 2 * (q.x * q.x + q.z * q.z)));
        arm.xScale = solution.xScale; arm.yScale = solution.stretch; arm.zScale = 1;
    }

    static Vector3f thirdPersonEndpoint(AbstractClientPlayer player, HumanoidArm side, ModelPart part) {
        Vector3f hand = thirdPersonHandLocal(handLocal(player, side), side == player.getMainArm())
              .mul(part.xScale, part.yScale, part.zScale);
        return new Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot).transform(hand)
              .add(part.x / 16F, part.y / 16F, part.z / 16F);
    }

    static void render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                       PlayerModel<?> model, HumanoidArm side, Solution solution) {
        ModelPart arm = side == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        ModelPart sleeve = side == HumanoidArm.RIGHT ? model.rightSleeve : model.leftSleeve;
        PartPose savedArm = arm.storePose(), savedSleeve = sleeve.storePose();
        Vector3f savedArmScale = new Vector3f(arm.xScale,arm.yScale,arm.zScale);
        Vector3f savedSleeveScale = new Vector3f(sleeve.xScale,sleeve.yScale,sleeve.zScale);
        boolean visibleArm = arm.visible, visibleSleeve = sleeve.visible;
        pose.pushPose();
        try {
            arm.resetPose(); sleeve.resetPose();
            arm.setPos(0,0,0); sleeve.setPos(0,0,0);
            arm.xRot = arm.yRot = arm.zRot = sleeve.xRot = sleeve.yRot = sleeve.zRot = 0;
            arm.xScale = arm.yScale = arm.zScale = sleeve.xScale = sleeve.yScale = sleeve.zScale = 1;
            arm.visible = true;
            sleeve.visible = player.isModelPartShown(side == HumanoidArm.RIGHT ? PlayerModelPart.RIGHT_SLEEVE : PlayerModelPart.LEFT_SLEEVE);
            pose.translate(solution.shoulder.x, solution.shoulder.y, solution.shoulder.z);
            pose.mulPose(solution.rotation);
            pose.scale(solution.xScale, solution.stretch, 1);
            if (!WeaponArmArmor.render(pose, buffers, light, player, model, side)) {
                var texture = player.getSkin().texture();
                arm.render(pose, buffers.getBuffer(RenderType.entitySolid(texture)), light, OverlayTexture.NO_OVERLAY);
                sleeve.render(pose, buffers.getBuffer(RenderType.entityTranslucent(texture)), light, OverlayTexture.NO_OVERLAY);
            }
        } finally {
            pose.popPose();
            arm.loadPose(savedArm); sleeve.loadPose(savedSleeve);
            arm.xScale=savedArmScale.x; arm.yScale=savedArmScale.y; arm.zScale=savedArmScale.z;
            sleeve.xScale=savedSleeveScale.x; sleeve.yScale=savedSleeveScale.y; sleeve.zScale=savedSleeveScale.z;
            arm.visible=visibleArm; sleeve.visible=visibleSleeve;
        }
    }

    record Solution(Vector3f shoulder, Quaternionf rotation, float xScale, float stretch) {
        Vector3f endpoint(AbstractClientPlayer player, HumanoidArm arm) {
            return rotation.transform(handLocal(player,arm).mul(xScale,stretch,1)).add(shoulder);
        }
    }
}
