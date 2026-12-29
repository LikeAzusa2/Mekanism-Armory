package dev.likeazusa2.mekanismarmory.client.codex;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.client.gun.GunRenderContext;
import dev.likeazusa2.mekanismarmory.client.gun.MekaRifleFirstPersonArms;
import net.minecraft.world.InteractionHand;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperPlayerPose;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryItems;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** The screen owns a stable hit plane. Mechanical recoil is confined to its backing model. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class CodexHands {
    private static final Map<AbstractClientPlayer, Long> READERS = new WeakHashMap<>();
    private static long lastTap, lastFrame, lastMotion;
    private static int lastX, lastY;
    private static float wristX, wristY, tapX, tapY;
    private static HumanoidArm previousSide;
    private static ItemStack preview;
    private CodexHands() {}

    public static boolean compact() {
        return ArmoryAudio.flatCodex();
    }

    public static void toggleCompact() {
        ArmoryAudio.toggleFlatCodex();
        lastFrame = 0;
    }

    public static void tap(double mx, double my) {
        lastTap = lastMotion = Util.getMillis();
        tapX = (float) mx;
        tapY = (float) my;
    }

    /** Receive only opening, closing and occasional key taps. No mouse positions cross the network. */
    public static void remote(int entityId, boolean open, boolean tap) {
        var level = Minecraft.getInstance().level;
        if (level == null || !(level.getEntity(entityId) instanceof AbstractClientPlayer player)) return;
        if (open) READERS.put(player, tap ? Util.getMillis() : 0L);
        else READERS.remove(player);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof CodexScreen) {
            event.setCanceled(true);
            return;
        }
        // Match the hand pass, including vanilla equip and swing interpolation. A second item retains its own hand.
        var player = mc.player;
        ItemStack held = event.getItemStack();
        if (player == null || mc.getCameraEntity() != player || !held.is(ArmoryItems.FIELD_CODEX.get())
              || !(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;
        boolean primary = event.getHand() == InteractionHand.MAIN_HAND;
        if (!primary && dev.likeazusa2.mekanismarmory.client.weapon.WeaponClientDispatch.handlesAttack(player.getMainHandItem())) return;
        event.setCanceled(true);
        var hand = primary ? player.getMainArm() : player.getMainArm().getOpposite();
        float side = hand == HumanoidArm.RIGHT ? 1 : -1;
        boolean both = primary && player.getOffhandItem().isEmpty();
        float swing = Mth.sin(event.getSwingProgress() * Mth.PI);
        float aspect = (float) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        float size = Math.min(1, aspect / 1.3F);
        Matrix4f mount = new Matrix4f().translation(side * (both ? 0F : .255F) * size,
              -.219F - .42F * event.getEquipProgress() + .05F * swing, -.695F)
              .rotateY(side * (both ? 0F : -.285F)).rotateX(-.32F + .115F * swing)
              .scale(size * (both ? .536F : .405F));
        PoseStack pose = event.getPoseStack();
        var buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        pose.pushPose();
        try {
            pose.mulPose(mount);
            render(player, held, pose, buffers, light);
            CodexStandby.draw(pose, buffers, Util.getMillis(), true);
        } finally {
            pose.popPose();
        }
        if (player.isInvisible()) return;
        MekaRifleFirstPersonArms.renderNativeArm(pose, buffers, light, player, renderer.getModel(), hand,
              mount.transformPosition(new Vector3f(side * .455F, -.166F, .069F)));
        if (both) {
            MekaRifleFirstPersonArms.renderNativeArm(pose, buffers, light, player, renderer.getModel(), hand.getOpposite(),
                  mount.transformPosition(new Vector3f(-side * .455F, -.166F, .069F)));
        }
    }

    private static float press(long millis) {
        return millis < 0 || millis >= 120 ? 0 : Mth.sin(millis * Mth.PI / 120F);
    }

    public static void tablet(GuiGraphics graphics, int x, int y, int w, int h, float open) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (preview == null) preview = ArmoryItems.FIELD_CODEX.asStack();
        float pressure = compact() ? 0 : press(Util.getMillis() - lastTap);
        PoseStack pose = graphics.pose();
        graphics.flush();
        pose.pushPose();
        try {
            pose.translate(x + w * .5F, y + h * .5F, -52);
            if (open < 1) pose.mulPose(Axis.XP.rotationDegrees(18F * (1 - open)));
            if (pressure > 0) {
                pose.mulPose(Axis.YP.rotationDegrees(.9F * pressure * ((tapX - x) / w - .5F)));
                pose.mulPose(Axis.XP.rotationDegrees(-.9F * pressure * ((tapY - y) / h - .5F)));
            }
            // Screen opening in the 96-pixel-wide body spans 88 x 44 pixels, centred on (8,8,8).
            pose.scale(w * 96F / 88F, -h * 96F / 44F, w);
            var source = mc.renderBuffers().bufferSource();
            render(mc.player, preview, pose, source, LightTexture.FULL_BRIGHT);
            if (open < 1) CodexStandby.draw(pose, source, Util.getMillis(), false);
        } finally {
            pose.popPose();
            graphics.flush();
        }
    }

    public static void arms(GuiGraphics graphics, int x, int y, int w, int h, int mx, int my,
          float open, boolean hover, boolean dragging) {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (compact() || player == null || player.isInvisible()
              || !(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;
        long now = Util.getMillis();
        HumanoidArm side = player.getMainArm();
        boolean reset = previousSide != side || lastFrame == 0 || now - lastFrame > 300;
        if (mx != lastX || my != lastY || dragging || reset) lastMotion = now;
        previousSide = side;
        lastX = mx;
        lastY = my;
        float follow = reset ? 1 : 1 - (float) Math.exp(-.024 * (now - lastFrame));
        lastFrame = now;
        float sign = side == HumanoidArm.RIGHT ? 1 : -1;
        float u = w / 328F, cx = x + w * .5F;
        float touch = press(now - lastTap);
        boolean tapping = now - lastTap < 120;
        float px = tapping ? tapX : mx, py = tapping ? tapY : my;

        // The pointer moves across the full glass, the player's wrist only travels
        // over its own lower corner. Keep the palm anchored while the tap rebounds.
        float lift = open < 1 ? 0 : dragging ? .78F : Math.max(touch, hover && now - lastMotion < 1400 ? .32F : 0);
        float inward = Mth.clamp((.456F * w - (px - cx) * sign) / (.62F * w), -.28F, 1);
        float up = Mth.clamp((y + h - py) / (.7F * h), 0, 1);
        float tx = cx + sign * (.456F * w - inward * (6 + 58 * lift) * u);
        // Leave the row of zoom and navigation controls above the fingertips.
        float restY = y + h + 26 * u;
        float ty = restY - (5 + 6 * up) * lift * u;
        wristX = Mth.lerp(follow, wristX, tx);
        wristY = Mth.lerp(follow, wristY, ty);
        graphics.flush();
        PoseStack pose = graphics.pose();
        var buffers = mc.renderBuffers().bufferSource();
        // Preserve the off-screen shoulder on narrow windows by moving the base,
        // never by scaling the arm along its length.
        float pixels = Math.max(.01F, pose.last().pose().m11());
        float bottom = (graphics.guiHeight() - pose.last().pose().m31()) / pixels;
        float bend = Mth.clamp((restY - wristY) / (11 * u), 0, 1);
        float grip = y + h * .84F;
        // Both palms ride the lower corners during lift. Scale the entire hand uniformly
        // as the perspective changes, keeping its proportions through the transition.
        float unit = u * Mth.lerp(open, 4.35F, 1F);
        arm(pose, buffers, player, renderer.getModel(), side.getOpposite(), cx - sign * w * Mth.lerp(open,.49F,.465F),
              Mth.lerp(open,grip,Math.max(y + h * 1.115F, bottom - 66 * u)), -sign, unit, 0);
        float palm = Math.max(wristY, bottom - (66 + 26 * bend) * u);
        arm(pose, buffers, player, renderer.getModel(), side, Mth.lerp(open,cx+sign*w*.49F,wristX), Mth.lerp(open,grip,palm), sign, unit, bend);
        graphics.flush();
    }

    private static void arm(PoseStack pose, MultiBufferSource buffers, AbstractClientPlayer player,
          PlayerModel<?> model, HumanoidArm side, float x, float y, float sign, float unit, float bend) {
        pose.pushPose();
        try {
            pose.translate(x, y, 210);
            pose.scale(156 * unit, -156 * unit, 76);
            SniperPlayerPose.renderTabletArm(pose, buffers, player, model, side,
                  new Vector3f(-sign * (.84F - .47F * bend), 1, -.49F + .20F * bend));
        } finally {
            pose.popPose();
        }
    }

    private record Hold(PlayerModel<?> model, Matrix4f mount) {}

    public static boolean pose(PlayerModel<?> model, AbstractClientPlayer player) {
        if (player.isSpectator() || !player.isAlive()) return false;
        boolean local = player == Minecraft.getInstance().player;
        if (local ? !(Minecraft.getInstance().screen instanceof CodexScreen) : !READERS.containsKey(player)) return false;
        if (!player.isHolding(ArmoryItems.FIELD_CODEX.get())) return false;
        float sign = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        float press = press(Util.getMillis() - (local ? lastTap : READERS.get(player)));
        Matrix4f mount = new Matrix4f().translation(0, model.body.y / 16F + .31F, -.64F)
              .rotateX(.82F).rotateZ(Mth.PI).scale(.69F);
        Vector3f operating = mount.transformPosition(new Vector3f(sign * .21F, -.05F, .16F - press * .115F));
        Vector3f supporting = mount.transformPosition(new Vector3f(-sign * .52F, -.19F, .02F));
        SniperPlayerPose.poseNativeArms(model, player, operating, supporting);
        model.head.xRot = .51F;
        model.hat.copyFrom(model.head);
        GunRenderContext.remember(Hold.class, new Hold(model, mount));
        return true;
    }

    public static boolean drawHeld(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack, HumanoidArm arm,
          PoseStack pose, MultiBufferSource buffers, int light) {
        Hold hold = GunRenderContext.sample(Hold.class);
        if (hold == null || hold.model != model) return false;
        boolean primary = player.getMainHandItem().is(ArmoryItems.FIELD_CODEX.get());
        if (arm == (primary ? player.getMainArm() : player.getMainArm().getOpposite()) && stack.is(ArmoryItems.FIELD_CODEX.get())) {
            pose.pushPose();
            try {
                pose.mulPose(hold.mount);
                render(player, stack, pose, buffers, light);
            } finally {
                pose.popPose();
            }
        }
        return true;
    }

    private static void render(AbstractClientPlayer player, ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light) {
        Minecraft.getInstance().getItemRenderer().renderStatic(player, stack, ItemDisplayContext.NONE, false,
              pose, buffers, player.level(), light, OverlayTexture.NO_OVERLAY, player.getId());
    }
}
