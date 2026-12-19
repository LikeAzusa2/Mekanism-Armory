package dev.likeazusa2.mekanismarmory.client.pistol;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.omega.input.OmegaAbilityClientState;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork.Mark;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolScan;
import dev.likeazusa2.mekanismarmory.common.module.PistolModule;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import mekanism.common.util.StorageUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import org.joml.Matrix4f;
import org.joml.Vector4f;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class PistolHud {
    private static final int MINT = 0x65FFE3;
    private static final int WHITE = 0xE1FFFC;
    private static final int AMBER = 0xFFB655;
    private static final Matrix4f WORLD = new Matrix4f();
    private static Vec3 camera = Vec3.ZERO;
    private static float focal;
    private static float anchorX;
    private static float anchorY;
    private static boolean anchored;

    private PistolHud() {
    }

    @SubscribeEvent
    public static void worldFrame(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        anchored = false;
        var player = Minecraft.getInstance().player;
        if (player == null || !(player.getMainHandItem().getItem() instanceof MekaPistolItem)) return;
        WORLD.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        camera = event.getCamera().getPosition();
        focal = event.getProjectionMatrix().m11();
    }

    /** Hand FOV and world FOV can differ. Only the floating panel follows the hand transform. */
    static void capturePanel(PoseStack pose) {
        var point = new Vector4f(0, 4.65F / 16, 4.81F / 16, 1);
        point.mul(pose.last().pose()).mul(RenderSystem.getModelViewMatrix()).mul(RenderSystem.getProjectionMatrix());
        if (point.w > .001F && point.isFinite()) {
            anchorX = .5F + .5F * point.x / point.w;
            anchorY = .5F - .5F * point.y / point.w;
            anchored = true;
        }
    }

    public static boolean active() {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.screen != null || mc.options.hideGui || !mc.options.getCameraType().isFirstPerson()
              || mc.getCameraEntity() != player || !player.isAlive() || player.isSpectator()
              || !(player.getMainHandItem().getItem() instanceof MekaPistolItem)) return false;
        var view = PistolClient.view(player);
        return view != null && view.state().scanning();
    }

    @SubscribeEvent
    public static void overlay(RenderGuiLayerEvent.Pre event) {
        if (!event.getName().equals(VanillaGuiLayers.CROSSHAIR)) return;
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || !(player.getMainHandItem().getItem() instanceof MekaPistolItem)
              || mc.getCameraEntity() != player || !player.isAlive() || player.isSpectator() || mc.screen != null
              || mc.options.hideGui || !mc.options.getCameraType().isFirstPerson()) return;
        var view = PistolClient.view(player);
        if (view == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        var gui = event.getGuiGraphics();
        float w = gui.guiWidth(), h = gui.guiHeight();
        if (view.state().duration() > 0) {
            float progress = view.reload(partial);
            if (progress < 1) {
                int y = (int) (h * .77F);
                gui.fill((int) w / 2 - 22, y, (int) w / 2 + 22, y + 3, 0xCF071A24);
                gui.fill((int) w / 2 - 22, y + 1, (int) w / 2 - 22 + Math.round(44 * progress),
                      y + 2, 0xEC78FEEA);
            }
            return;
        }
        float alpha = view.scan(partial);
        if (alpha < .01F) return;
        event.setCanceled(true);
        boolean small = w < 480 || h < 300;
        float radius = (float) (.5 * h * focal * Math.tan(Math.toRadians(PistolScan.HALF_ANGLE + PistolModule.extraDegrees(player.getMainHandItem()))));
        float side = player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
        float scale = small ? .72F : Mth.clamp(h / 395, .86F, 1.45F);
        float pw = small ? 66 : 86;
        float x = Mth.clamp(anchored ? w * anchorX : w * (.5F + side * .23F), scale * pw / 2 + 5, w - scale * pw / 2 - 5);
        float y = Mth.clamp((anchored ? h * anchorY : h * .68F) - 5, 53 * scale, h - 38);
        int slots = view.panelSlots();
        var labels = new Label[PistolScan.MAX_SLOTS];
        try (var ink = new HoloInk(gui)) {
            if (radius > 1 && Float.isFinite(radius)) {
                // Keep the world-space cone intact but leave the hand-mounted panel and rear digits readable.
                float halfWidth = Math.max(scale * (pw / 2 + 6), h * .075F);
                var gap = new HoloInk.Cutout(x - halfWidth, y - 51 * scale, x + halfWidth, y + h * .18F);
                ring(ink, w * .5F, h * .5F, radius, alpha, gap);
            }
            if (view.state().scanning()) {
                for (var mark : view.state().marks()) marker(ink, gui, view, mark, partial, small, x, y, scale, labels, slots);
            }
        }
        for (Label label : labels) {
            if (label != null) text(gui, label.text, label.x, label.y + 1.6F * label.size, label.size, label.color);
        }
        panel(gui, view, x, y, scale, pw, side, alpha, partial, small, slots);
    }

    private static void ring(HoloInk ink, float x, float y, float r, float alpha, HoloInk.Cutout gap) {
        int steps = Math.clamp((int) (r * .24), 10, 48);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI * i / 4;
            ink.arc(x, y, r - 1.15F, r + 1.15F, a + .034, a + .75, steps, tint(0x001824, 51 * alpha), gap);
            ink.arc(x, y, r - .46F, r + .46F, a + .034, a + .75, steps, tint(MINT, 128 * alpha), gap);
            float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
            float size = (i & 1) == 0 ? 3.5F : 1.55F;
            if (!gap.contains(x + r * dx, y + r * dy)) {
                ink.line(x + (r - size) * dx, y + (r - size) * dy, x + (r + size) * dx, y + (r + size) * dy,
                      1, tint(WHITE, 210 * alpha));
            }
            if ((i & 1) == 0) ink.line(x + 3 * dx, y + 3 * dy, x + 7 * dx, y + 7 * dy, 1, 0xDDDEFFFE);
        }
        ink.rect(x - .85F, y - .85F, 1.7F, 1.7F, 0xFFFFFFFF);
    }

    // The wire format reserves LOCK_TICKS for server-confirmed readiness at either duration.
    private static int lockDuration() {
        return PistolScan.LOCK_TICKS - PistolModule.ticksSaved(Minecraft.getInstance().player.getMainHandItem());
    }

    private static void marker(HoloInk ink, GuiGraphics gui, PistolClient.View view, Mark mark, float partial, boolean small,
                               float anchorX, float anchorY, float scale, Label[] labels, int slots) {
        Minecraft mc = Minecraft.getInstance();
        if (mark.ticks() < 0 || !(mc.level.getEntity(mark.entityId()) instanceof LivingEntity entity)
              || !entity.isAlive() || entity.isInvisibleTo(mc.player) || !view.visible(mark, entity)) return;
        Vec3 pos = PistolScan.center(entity).add(entity.getPosition(partial).subtract(entity.position())).subtract(camera);
        Vector4f clip = WORLD.transform(new Vector4f((float) pos.x, (float) pos.y, (float) pos.z, 1));
        if (clip.w <= 0 || !clip.isFinite() || Math.abs(clip.x) > clip.w || Math.abs(clip.y) > clip.w) return;
        float x = (1 + clip.x / clip.w) * .5F * gui.guiWidth();
        float y = (1 - clip.y / clip.w) * .5F * gui.guiHeight();
        boolean ready = mark.ticks() == PistolScan.LOCK_TICKS;
        float phase = ready ? 1 : Math.min(.96F, (view.elapsed(partial) + mark.ticks()) / lockDuration());
        float unit = gui.guiHeight() * .5F * focal / clip.w;
        float half = Mth.clamp(unit * entity.getBbHeight() * .55F, 9, 36) + (1 - phase) * 4;
        float width = Mth.clamp(unit * entity.getBbWidth() * .72F, 8, 26) + (1 - phase) * 4;
        float top = y - half;
        int color = ready ? 0xFF84FFE7 : 0xC2A8F7FF;
        for (int i = 0; i < 4; i++) {
            float sx = (i & 1) == 0 ? 1 : -1, sy = (i & 2) == 0 ? 1 : -1;
            float px = x + sx * width, py = y + sy * half, length = 3 + phase * 3;
            ink.line(px, py, px - sx * length, py, 2.35F, 0x77021A1A);
            ink.line(px, py, px, py - sy * length, 2.35F, 0x77021A1A);
            ink.line(px, py, px - sx * length, py, 1.2F, color);
            ink.line(px, py, px, py - sy * length, 1.2F, color);
            if (!ready) {
                ink.line(x + sx * 3, top, x, top + sy * 3, .95F, color);
            }
        }
        if (ready) ink.quad(x - 3.2F, top, x, top + 3.2F, x + 3.2F, top, x, top - 3.2F, color);
        float flash = view.flash(mark.slot(), partial);
        if (flash > 0) {
            for (int i = 1; i < 12; i++) {
                ink.line(Mth.lerp(i / 12F, anchorX, x), Mth.lerp(i / 12F, anchorY, y),
                      Mth.lerp((i + .38F) / 12, anchorX, x), Mth.lerp((i + .38F) / 12, anchorY, y), .8F, tint(MINT, 135 * flash));
            }
        }
        String label = "0" + Integer.bitCount(slots & ((1 << (mark.slot() + 1)) - 1));
        if (!small) {
            label += " · " + (int) Math.ceil(pos.length()) + "m";
            for (var entry : OmegaAbilityClientState.scanTargets()) {
                if (entry.entityId() == mark.entityId()) {
                    label += "  " + (int) Math.ceil(entry.health()) + "♥ " + entry.armor() + "◆";
                    break;
                }
            }
        }
        float size = Math.max(.72F, .83F * scale);
        float radius = (mc.font.width(label) * .5F + 3) * size;
        float cx = Mth.clamp(x, radius + 1, gui.guiWidth() - radius - 1);
        float cy = top - 6 - size * 11;
        // Stack only the overlapping ones.
        for (int pass = 0; pass < labels.length; pass++) {
            for (Label other : labels) {
                if (other != null && Math.abs(other.x - cx) < radius + other.radius + 2 && Math.abs(other.y - cy) < 12 * size) {
                    cy = other.y - 13 * size;
                }
            }
        }
        labels[mark.slot()] = new Label(cx, cy, radius, size, label, color);
        ink.rect(cx - radius, cy, radius * 2, 11 * size, 0xAF031823);
    }

    private record Label(float x, float y, float radius, float size, String text, int color) {
    }

    private static void panel(GuiGraphics gui, PistolClient.View view, float x, float y, float scale,
                              float width, float side, float alpha, float partial, boolean small, int slots) {
        var stack = Minecraft.getInstance().player.getMainHandItem();
        int n = PistolState.rounds(stack);
        var energy = StorageUtils.getEnergyContainer(stack, 0);
        float charge = energy == null ? 0 : energy.getEnergy() / (float) Math.max(1, energy.getMaxEnergy());
        int edge = tint(MINT, 210 * alpha);
        float bottom = 43;
        gui.pose().pushPose();
        try {
            gui.pose().translate(x, y + (1 - alpha) * 9, 0);
            gui.pose().scale(scale, scale, 1);
            gui.pose().mulPose(com.mojang.math.Axis.ZP.rotation(-.067F * side));
            gui.pose().translate(-width / 2, -bottom, 0);
            try (var ink = new HoloInk(gui)) {
                int bg = tint(0x031723, 198 * alpha);
                ink.quad(6, 0, 0, 6, width, 6, width - 6, 0, bg);
                ink.rect(0, 6, width, bottom - 12, bg);
                ink.quad(0, bottom - 6, 0, bottom, width - 6, bottom, width, bottom - 6, bg);
                ink.line(0, 6, 6, 0, 1.4F, edge);
                ink.line(6, 0, width - 6, 0, .83F, edge);
                ink.line(width - 6, 0, width, 6, .83F, edge);
                ink.line(width, 6, width, bottom - 6, .83F, edge);
                ink.line(width, bottom - 6, width - 6, bottom, 1.35F, edge);
                ink.line(width - 6, bottom, 0, bottom, .74F, edge);
                ink.line(0, bottom, 0, 6, .74F, edge);
                ink.line(5, .4F, 23, .4F, 1.65F, tint(WHITE, 235 * alpha));
                ink.quad(width / 2 - 16, bottom, width / 2 - 4, bottom + 6, width / 2 + 4, bottom + 6, width / 2 + 16, bottom,
                      tint(MINT, 54 * alpha));
                int count = Integer.bitCount(slots);
                float span = (width - 9) / count;
                int column = 0;
                for (int i = 0; i < PistolScan.MAX_SLOTS; i++) {
                    if ((slots & 1 << i) == 0) continue;
                    float left = 4.5F + span * (side > 0 ? column : count - 1 - column);
                    column++;
                    float bar = span - (count > PistolScan.BASE_SLOTS ? 3F : 3.7F);
                    ink.quad(left + 1.6F, 25, left, 32, left + bar, 32, left + bar + 1.6F, 25, tint(0x33626A, 171 * alpha));
                    float mid = left + (bar + 1.6F) / 2;
                    float glyph = Math.min(1, bar / 9);
                    boolean ready = false;
                    for (Mark mark : view.state().marks()) {
                        if (mark.slot() != i) continue;
                        if (mark.ticks() < 0) {
                            ink.line(left + bar * .5F - 2, 32, left + bar * .5F + 3, 25, 1.65F, tint(AMBER, 238 * alpha));
                        } else {
                            ready = mark.ticks() == PistolScan.LOCK_TICKS;
                            float filled = ready ? bar
                                  : bar * Math.min(.95F, (view.elapsed(partial) + mark.ticks()) / lockDuration());
                            ink.quad(left + 1.6F, 25, left, 32, left + filled, 32, left + filled + 1.6F, 25, tint(MINT, 225 * alpha));
                        }
                        break;
                    }
                    var feedback = view.feedback(i);
                    if (feedback == PistolClient.Feedback.FLYING) {
                        ink.rect(mid - 4 * glyph, 28, 8 * glyph, 1.25F, tint(ready ? 0x113443 : WHITE, 231 * alpha));
                    } else if (feedback == PistolClient.Feedback.HIT) {
                        ink.line(mid - 3 * glyph, 28, mid - 1, 30, 1.25F, tint(ready ? 0x113443 : MINT, 253 * alpha));
                        ink.line(mid - 1, 30, mid + 3 * glyph, 26, 1.25F, tint(ready ? 0x113443 : MINT, 253 * alpha));
                    } else if (feedback == PistolClient.Feedback.STOP) {
                        ink.line(mid - 2, 26, mid + 2, 30, 1.25F, tint(ready ? 0x733502 : AMBER, 238 * alpha));
                        ink.line(mid - 2, 30, mid + 2, 26, 1.25F, tint(ready ? 0x733502 : AMBER, 238 * alpha));
                    }
                }
                ink.rect(5, 37, width - 10, 1.1F, tint(0x40616A, 185 * alpha));
                ink.rect(5, 37, (width - 10) * charge, 1.1F, tint(charge < .08F ? AMBER : WHITE, 239 * alpha));
            }
            if (alpha > .1F) {
                String remaining = n < 10 ? "0" + n : Integer.toString(n);
                text(gui, remaining, 18, 6, 1.87F, tint(n > 2 ? WHITE : AMBER, 255 * alpha));
                text(gui, "/12", 43, 13, .9F, tint(0x9CD8D9, 230 * alpha));
                if (!small) text(gui, "P01", width - 15, 8, .92F, edge);
            }
        } finally {
            gui.pose().popPose();
        }
    }

    private static void text(GuiGraphics gui, String text, float x, float y, float size, int color) {
        gui.pose().pushPose();
        try {
            gui.pose().translate(x, y, 0);
            gui.pose().scale(size, size, 1);
            var font = Minecraft.getInstance().font;
            gui.drawString(font, text, -font.width(text) / 2, 0, color, true);
        } finally {
            gui.pose().popPose();
        }
    }

    private static int tint(int rgb, float alpha) {
        return Math.round(alpha) << 24 | rgb;
    }
}
