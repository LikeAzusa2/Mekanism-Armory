package dev.likeazusa2.mekanismarmory.client.pistol;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.gun.GunRenderContext;
import dev.likeazusa2.mekanismarmory.client.gun.MekaRifleFirstPersonArms;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperPlayerPose;
import dev.likeazusa2.mekanismarmory.client.weapon.ThirdPersonWeaponPose;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class PistolHands {
    private PistolHands() {
    }

    public static void renderHand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || !(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;
        if (mc.getCameraEntity() != player) {
            event.setCanceled(true);
            return;
        }
        float partial = event.getPartialTick();
        var animation = PistolAnimation.sample(player, partial);
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (animation.reloading()) event.setCanceled(true);
            return;
        }
        event.setCanceled(true);
        PoseStack pose = event.getPoseStack();
        var hand = player.getMainArm();
        var mount = animation.firstPerson(PistolClient.draw(partial));
        var context = hand == HumanoidArm.RIGHT ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND : ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
        draw(pose, event.getMultiBufferSource(), event.getPackedLight(), player, context, mount, animation);
        if (player.isInvisible()) return;
        var grip = mount.transformPosition(PistolAnimation.grip());
        // Contact the side of the grip while tilted so the outer armor clears the cartridge.
        grip.add(animation.side() * .052F * animation.tilt(), -.025F * animation.tilt(), 0);
        MekaRifleFirstPersonArms.renderNativeArm(pose, event.getMultiBufferSource(), event.getPackedLight(),
              player, renderer.getModel(), hand, grip);
        if (animation.reloading()) {
            Vector3f support = new Vector3f(-animation.side() * .38F, -.85F, -.34F)
                  .lerp(mount.transformPosition(animation.support(true)), animation.reach());
            MekaRifleFirstPersonArms.renderNativeArm(pose, event.getMultiBufferSource(), event.getPackedLight(),
                  player, renderer.getModel(), hand.getOpposite(), support);
        }
    }

    private record Sample(PlayerModel<?> model, Matrix4f mount, PistolAnimation animation) {
    }

    public static void pose(PlayerModel<?> model, AbstractClientPlayer player) {
        if (player.isSpectator() || !player.isAlive()) return;
        var anim = PistolAnimation.sample(player, Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(true));
        var rotation = ThirdPersonWeaponPose.rotation(model.head.yRot, model.head.xRot);
        Vector3f forward = rotation.transform(new Vector3f(0, 0, -1));
        ThirdPersonWeaponPose.turnBody(model, forward);
        var hand = player.getMainArm();
        Vector3f shoulder = ThirdPersonWeaponPose.shoulderContact(model, hand);
        Vector3f grip = rotation.transform(new Vector3f(-anim.side() * (.07F + .163F * anim.tilt()), -.048F + .06F * anim.scan(),
              -.485F - anim.scan() * .03F + anim.tilt() * .147F + anim.kick() * .025F)).add(shoulder);
        Matrix4f mount = new Matrix4f().translation(grip).rotate(rotation)
              .rotateY(anim.side() * anim.tilt() * .48F).rotateZ(-anim.side() * anim.tilt() * .69F)
              .rotateX(anim.kick() * .115F + anim.tilt() * .2F).scale(.68F)
              .translate(PistolAnimation.grip().negate());
        Vector3f support = null;
        if (anim.reloading()) {
            support = ThirdPersonWeaponPose.shoulderContact(model, hand.getOpposite()).add(0, .53F, 0)
                  .lerp(mount.transformPosition(anim.support(false)), anim.reach());
        }
        GunRenderContext.remember(Sample.class, new Sample(model, mount, anim));
        SniperPlayerPose.poseNativeArms(model, player, grip, support);
        ThirdPersonWeaponPose.followBarrel(model, forward);
    }

    public static boolean drawHeld(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack, HumanoidArm hand,
                                   ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light) {
        var sample = GunRenderContext.sample(Sample.class);
        if (sample == null || sample.model != model) return false;
        if (hand != player.getMainArm()) return sample.animation.reloading();
        if (!(stack.getItem() instanceof MekaPistolItem)) return false;
        draw(pose, buffers, light, player, context, sample.mount, sample.animation);
        return true;
    }

    private static void draw(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer owner, ItemDisplayContext context,
          Matrix4f mount, PistolAnimation anim) {
        pose.pushPose();
        try {
            pose.mulPose(mount);
            if (context.firstPerson()) PistolHud.capturePanel(pose);
            pose.translate(-.5, -.5, -.5);
            PistolModels.drawPistol(owner.getMainHandItem(), context, pose, buffers, light, OverlayTexture.NO_OVERLAY, owner, anim);
        } finally {
            pose.popPose();
        }
    }
}
