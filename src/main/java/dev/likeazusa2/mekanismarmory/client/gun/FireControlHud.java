package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperClientState;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperView;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.InteractionHand;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** Angular selection boundary only. Target choice and correction remain server-side. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class FireControlHud {
    private static float focalScale;

    private FireControlHud() {
    }

    @SubscribeEvent
    public static void projection(RenderLevelStageEvent event) {
        // The GUI projection no longer contains the world's variable FOV or optical zoom.
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            focalScale = event.getProjectionMatrix().m11();
        }
    }

    public static void render(GuiGraphics gui, float partial) {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || !player.isAlive() || player.isSpectator() || mc.getCameraEntity() != player
              || !player.isUsingItem() || player.getUsedItemHand() != InteractionHand.MAIN_HAND) return;
        var stack = player.getMainHandItem();
        float ads;
        if (stack.getItem() instanceof MekaRifleItem && !GunClientState.isReloading()) {
            ads = RifleAim.progress(player, partial);
        } else if (stack.getItem() instanceof MekaSniperItem && !SniperClientState.busyFor(player.getUUID(), stack, partial)) {
            ads = SniperView.adsProgress(partial);
        } else {
            return;
        }
        if (ads <= 0) return;
        var installed = ArmoryOmegaModules.installed(player, OmegaModule.Kind.FIRE_CONTROL_SERVO);
        if (installed == null || !installed.isEnabled()) return;
        var servo = installed.getCustomInstance();
        if (!servo.flag("servo_hud") || !servo.flag("aim_assist") || servo.number("assist_range") <= 0 || servo.number("assist_speed") <= 0
              || !(servo.flag("target_hostile") || servo.flag("target_neutral") || servo.flag("target_friendly")
              || servo.flag("target_players"))) return;
        float radius = (float) (gui.guiHeight() * .5 * focalScale * Math.tan(Math.toRadians(servo.number("assist_cone"))));
        if (!Float.isFinite(radius) || radius < 1) return;

        gui.flush();
        var buffers = mc.renderBuffers().bufferSource();
        var type = RenderType.gui();
        var vertices = buffers.getBuffer(type);
        Matrix4f pose = new Matrix4f(gui.pose().last().pose()).translate(gui.guiWidth() * .5F, gui.guiHeight() * .5F, 0);
        // Leave the central sight and the four axes unobstructed.
        int steps = Math.clamp((int) Math.ceil(radius / 4), 6, 64);
        for (int i = 0; i < 8; i++) {
            double start = i * Math.PI / 4;
            arc(vertices, pose, radius, 2.1F, start + .065, start + .72, steps, tint(0x061925, 34, ads));
            arc(vertices, pose, radius, .9F, start + .065, start + .72, steps, tint(0x53e4e0, 86, ads));
            float length = i % 2 == 0 ? 4 : 2;
            double width = .75 / radius;
            arc(vertices, pose, radius + length * .5F, length + 1, start - width, start + width, 1, tint(0xb4fffa, 112, ads));
        }
        buffers.endBatch(type);
    }

    private static int tint(int rgb, int alpha, float ads) {
        return (Math.round(alpha * ads) << 24) | rgb;
    }

    private static void arc(VertexConsumer out, Matrix4f pose, float radius, float width, double start, double end,
          int steps, int color) {
        float inner = radius - width * .5F, outer = radius + width * .5F;
        float x = (float) Math.cos(start), y = (float) Math.sin(start);
        for (int i = 1; i <= steps; i++) {
            double angle = start + (end - start) * i / steps;
            float nx = (float) Math.cos(angle), ny = (float) Math.sin(angle);
            out.addVertex(pose, x * inner, y * inner, 0).setColor(color);
            out.addVertex(pose, nx * inner, ny * inner, 0).setColor(color);
            out.addVertex(pose, nx * outer, ny * outer, 0).setColor(color);
            out.addVertex(pose, x * outer, y * outer, 0).setColor(color);
            x = nx;
            y = ny;
        }
    }
}
