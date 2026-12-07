package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class SniperFirstPerson {
    private SniperFirstPerson() { }

    public static void renderHand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !(player.getMainHandItem().getItem() instanceof MekaSniperItem)) return;
        // This heavy weapon always occupies both native arms, including when a separate offhand item is equipped.
        event.setCanceled(true);
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        var stack = player.getMainHandItem();
        SniperAnimation.Frame frame = SniperAnimation.sample(player.getUUID(), stack, event.getPartialTick(), true);
        if (frame.adsProgress() >= 0.999F) return;
        HumanoidArm primary = player.getMainArm();
        boolean left = primary == HumanoidArm.LEFT;
        ItemDisplayContext context = left ? ItemDisplayContext.FIRST_PERSON_LEFT_HAND : ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
        PoseStack pose = event.getPoseStack();
        Matrix4f mount = SniperView.firstPersonMount(primary, frame.adsProgress());
        pose.pushPose();
        SniperRenderContext.push(frame);
        try {
            SniperView.applyFirstPerson(pose,player,stack,primary,event.getPartialTick());
            mc.getItemRenderer().renderStatic(player,stack,context,left,pose,event.getMultiBufferSource(),player.level(),
                  event.getPackedLight(),OverlayTexture.NO_OVERLAY,player.getId()+context.ordinal());
        } finally {
            SniperRenderContext.pop();
            pose.popPose();
        }
        if (player.isInvisible() || !(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;
        PlayerModel<?> model = renderer.getModel();
        for (boolean main : new boolean[]{true,false}) {
            HumanoidArm side = main ? primary : primary.getOpposite();
            Vector3f target = mount.transformPosition(handTarget(frame, main));
            Vector3f shoulder = firstPersonShoulder(primary,main);
            SniperNativeArms.render(pose,event.getMultiBufferSource(),event.getPackedLight(),player,model,side,
                  SniperNativeArms.solve(player,side,shoulder,target));
        }
    }

    private static Vector3f firstPersonShoulder(HumanoidArm primary, boolean main) {
        float side = primary == HumanoidArm.RIGHT ? 1 : -1;
        // Fixed view-model shoulders stay below the camera; they do not follow a travelling bolt/magazine hand.
        return main ? new Vector3f(side * 0.52F,-0.73F,-0.40F) : new Vector3f(-side * 0.20F,-0.73F,-0.95F);
    }

    static Vector3f handTarget(SniperAnimation.Frame frame, boolean main) {
        Vector3f target = frame.handTarget(main);
        if (!main) return target;
        Matrix4f fixed = frame.partTransform("fixed");
        Vector3f rest = fixed.transformPosition(new Vector3f(.5F, .5F, .5F)).sub(.5F, .5F, .5F);
        // The source locator is at the receiver origin; the actual angled pistol grip
        // is below and behind it. Seat the hand on its outer face, including Meka gloves.
        // Fade this seating offset out as the authored hand travels to the bolt.
        float seated = Math.clamp(1 - target.distance(rest) / .2F, 0, 1);
        return target.add(fixed.transformDirection(new Vector3f(2.2F / 16F, -3F / 16F, 1.8F / 16F)).mul(seated));
    }

    /** Native-arm endpoint/scale evidence in the same hand frame used by RenderHandEvent. */
    public static HandMetrics inspect(LocalPlayer player, float partialTick) {
        var frame = SniperAnimation.sample(player.getUUID(),player.getMainHandItem(),partialTick,true);
        Matrix4f mount = SniperView.firstPersonMount(player.getMainArm(),frame.adsProgress());
        Vector3f primary = mount.transformPosition(handTarget(frame,true)), support = mount.transformPosition(handTarget(frame,false));
        var p = SniperNativeArms.solve(player,player.getMainArm(),firstPersonShoulder(player.getMainArm(),true),primary);
        var s = SniperNativeArms.solve(player,player.getMainArm().getOpposite(),firstPersonShoulder(player.getMainArm(),false),support);
        return new HandMetrics(mount,primary,support,p.endpoint(player,player.getMainArm()),s.endpoint(player,player.getMainArm().getOpposite()),p.stretch(),s.stretch());
    }

    public record HandMetrics(Matrix4f mount, Vector3f primaryTarget, Vector3f supportTarget, Vector3f primaryEndpoint, Vector3f supportEndpoint,
                              float primaryReachScale, float supportReachScale) {
        public float primaryError() { return primaryTarget.distance(primaryEndpoint); }
        public float supportError() { return supportTarget.distance(supportEndpoint); }
    }
}
