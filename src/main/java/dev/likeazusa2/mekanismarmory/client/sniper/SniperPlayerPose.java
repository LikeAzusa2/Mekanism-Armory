package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.gun.GunRenderContext;
import dev.likeazusa2.mekanismarmory.client.weapon.ThirdPersonWeaponPose;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Third-person native skin/sleeves, with a shoulder/aim mount independent of either moving action target. */
public final class SniperPlayerPose {
    private static final float SCALE = 0.57F;
    private static final Map<ModelPart, Vector3f> ORIGINAL_SCALES = new WeakHashMap<>();
    private SniperPlayerPose() { }

    /** Native skin or equipped arm in tablet space. The palm pivots independently of the pointer. */
    public static void renderTabletArm(PoseStack pose, MultiBufferSource buffers, AbstractClientPlayer player,
          PlayerModel<?> model, HumanoidArm side, Vector3f direction) {
        Vector3f local = SniperNativeArms.handLocal(player, side);
        Quaternionf rotation = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), direction.normalize());
        Vector3f pivot = rotation.transform(local).negate();
        SniperNativeArms.render(pose, buffers, net.minecraft.client.renderer.LightTexture.FULL_BRIGHT, player, model, side,
              new SniperNativeArms.Solution(pivot, rotation, 1, 1));
    }

    public static void restoreNativeScales(PlayerModel<?> model) {
        for (ModelPart part : new ModelPart[]{model.rightArm,model.leftArm,model.rightSleeve,model.leftSleeve}) {
            Vector3f original = ORIGINAL_SCALES.remove(part);
            if (original != null) { part.xScale=original.x; part.yScale=original.y; part.zScale=original.z; }
        }
    }

    public static void posePlayerModel(PlayerModel<?> model, AbstractClientPlayer player) {
        if (!holds(player)) return;
        float partial = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true);
        var frame = SniperAnimation.sample(player.getUUID(),player.getMainHandItem(),partial,false);
        Matrix4f orientation = orientation(model, player, frame);
        Vector3f barrel = frame.partTransform("fixed").transformDirection(new Vector3f(0, 0, -1));
        Vector3f forward = orientation.transformDirection(barrel).normalize();
        ThirdPersonWeaponPose.turnBody(model, forward);
        Pose pose = solve(model,player,frame,orientation);
        GunRenderContext.remember(RenderSample.class, new RenderSample(model, frame, pose));
        poseNativeArms(model, player, pose.primaryTarget, pose.supportTarget);
        ThirdPersonWeaponPose.followBarrel(model, forward);
    }

    /** Reuse the native skin/sleeve fit for both firearms, restoring all scales before the next vanilla pose. */
    public static void poseNativeArms(PlayerModel<?> model, AbstractClientPlayer player, Vector3f primaryTarget, Vector3f supportTarget) {
        // Read the actual shoulder line: the torso's Euler yRot folds beyond +/-90 degrees.
        Vector3f rightSocket = ThirdPersonWeaponPose.shoulderPivot(model, HumanoidArm.RIGHT);
        Vector3f leftSocket = ThirdPersonWeaponPose.shoulderPivot(model, HumanoidArm.LEFT);
        float bodyYaw = (float) Math.atan2(rightSocket.z - leftSocket.z, leftSocket.x - rightSocket.x);
        for (boolean primary : new boolean[]{true,false}) {
            if (!primary && supportTarget == null) continue;
            HumanoidArm side = primary ? player.getMainArm() : player.getMainArm().getOpposite();
            ModelPart arm = arm(model,side), sleeve = sleeve(model,side);
            ORIGINAL_SCALES.putIfAbsent(arm,new Vector3f(arm.xScale,arm.yScale,arm.zScale));
            ORIGINAL_SCALES.putIfAbsent(sleeve,new Vector3f(sleeve.xScale,sleeve.yScale,sleeve.zScale));
            SniperNativeArms.apply(arm,SniperNativeArms.solveThirdPerson(player,side,ThirdPersonWeaponPose.shoulderContact(model,side),primary ? primaryTarget : supportTarget,bodyYaw));
            sleeve.copyFrom(arm);
        }
    }

    public static boolean drawHeld(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack, HumanoidArm hand,
                                   ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light) {
        if (!holds(player)) return false;
        if (hand != player.getMainArm()) return true;
        if (!(stack.getItem() instanceof MekaSniperItem)) return false;
        Minecraft mc = Minecraft.getInstance();
        RenderSample sample = renderSample(model, player, mc.getTimer().getGameTimeDeltaPartialTick(true));
        SniperAnimation.Frame frame = sample.frame;
        Pose mount = sample.pose;
        PoseStack display = new PoseStack();
        boolean left = hand == HumanoidArm.LEFT;
        mc.getItemRenderer().getModel(stack,player.level(),player,player.getId()+context.ordinal()).applyTransform(context,display,left);
        pose.pushPose();
        SniperRenderContext.push(frame);
        try {
            pose.mulPose(mount.mount);
            pose.mulPose(new Matrix4f(display.last().pose()).invert());
            mc.getEntityRenderDispatcher().getItemInHandRenderer().renderItem(player,stack,context,left,pose,buffers,light);
        } finally { SniperRenderContext.pop(); pose.popPose(); }
        return true;
    }

    /** Compare actual native palms against this render's authored hand targets. */
    public static Pose inspect(PlayerModel<?> model, AbstractClientPlayer player, float partialTick) {
        Pose pose = renderSample(model, player, partialTick).pose;
        HumanoidArm primary = player.getMainArm();
        return new Pose(pose.mount, pose.primaryTarget, pose.supportTarget,
              SniperNativeArms.thirdPersonEndpoint(player, primary, arm(model, primary)),
              SniperNativeArms.thirdPersonEndpoint(player, primary.getOpposite(), arm(model, primary.getOpposite())),
              ThirdPersonWeaponPose.shoulderContact(model, primary), ThirdPersonWeaponPose.shoulderContact(model, primary.getOpposite()), arm(model, primary).yScale,
              arm(model, primary.getOpposite()).yScale, pose.clipName, pose.timeSeconds, pose.adsProgress);
    }

    private static RenderSample renderSample(PlayerModel<?> model, AbstractClientPlayer player, float partialTick) {
        RenderSample sample = GunRenderContext.sample(RenderSample.class);
        if (sample != null && sample.model == model) return sample;
        var frame = SniperAnimation.sample(player.getUUID(), player.getMainHandItem(), partialTick, false);
        return new RenderSample(model, frame, solve(model, player, frame, orientation(model, player, frame)));
    }

    private record RenderSample(PlayerModel<?> model, SniperAnimation.Frame frame, Pose pose) { }

    private static Matrix4f orientation(PlayerModel<?> model, AbstractClientPlayer player, SniperAnimation.Frame frame) {
        // The third-person stock and muzzle use the same head/view input as the player; the
        // former hip-only yaw offset moved the rendered barrel away from the crosshair.
        Quaternionf rotation = thirdPersonAimRotation(model.head.yRot, model.head.xRot);
        float side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        return new Matrix4f().rotate(rotation).scale(side*SCALE,SCALE,SCALE);
    }

    /** View-aligned third-person sniper orientation, shared by the stock and muzzle solve. */
    static Quaternionf thirdPersonAimRotation(float headYaw, float headPitch) {
        return ThirdPersonWeaponPose.rotation(headYaw, headPitch);
    }

    private static Pose solve(PlayerModel<?> model, AbstractClientPlayer player, SniperAnimation.Frame frame, Matrix4f orientation) {
        HumanoidArm primary = player.getMainArm();
        Vector3f primaryShoulder = ThirdPersonWeaponPose.shoulderContact(model,primary), supportShoulder = ThirdPersonWeaponPose.shoulderContact(model,primary.getOpposite());
        // fixed.obj rear-pad centre, including the actual fixed-part animation. Its delta is in baked (+0.5) space.
        Vector3f stock = frame.partTransform("fixed").transformPosition(new Vector3f(.5F, .5F + 1.55F / 16F, .5F + 12.23F / 16F)).sub(.5F, .5F, .5F);
        Vector3f translation = ThirdPersonWeaponPose.shoulderMount(
              ThirdPersonWeaponPose.shoulderContact(model, primary), orientation, stock);
        Matrix4f mount = new Matrix4f().translation(translation).mul(orientation);
        Vector3f primaryTarget = mount.transformPosition(frame.handTarget(true));
        Vector3f supportTarget = mount.transformPosition(frame.handTarget(false));
        Vector3f primaryEndpoint = SniperNativeArms.thirdPersonEndpoint(player,primary,arm(model,primary));
        Vector3f supportEndpoint = SniperNativeArms.thirdPersonEndpoint(player,primary.getOpposite(),arm(model,primary.getOpposite()));
        return new Pose(mount,primaryTarget,supportTarget,primaryEndpoint,supportEndpoint,primaryShoulder,supportShoulder,
              arm(model,primary).yScale,arm(model,primary.getOpposite()).yScale,frame.clipName(),frame.timeSeconds(),frame.adsProgress());
    }

    private static boolean holds(AbstractClientPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getMainHandItem().getItem() instanceof MekaSniperItem;
    }
    private static ModelPart arm(PlayerModel<?> model, HumanoidArm side) { return side == HumanoidArm.RIGHT ? model.rightArm : model.leftArm; }
    private static ModelPart sleeve(PlayerModel<?> model, HumanoidArm side) { return side == HumanoidArm.RIGHT ? model.rightSleeve : model.leftSleeve; }

    public record Pose(Matrix4f mount, Vector3f primaryTarget, Vector3f supportTarget, Vector3f primaryEndpoint, Vector3f supportEndpoint,
                       Vector3f primaryShoulder, Vector3f supportShoulder, float primaryReachScale, float supportReachScale,
                       String clipName, double timeSeconds, float adsProgress) {
        public float primaryError() { return primaryTarget.distance(primaryEndpoint); }
        public float supportError() { return supportTarget.distance(supportEndpoint); }
    }
}
