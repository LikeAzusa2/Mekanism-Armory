package dev.likeazusa2.mekanismarmory.client.horizon;

import dev.likeazusa2.mekanismarmory.client.pistol.HoloInk;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector4f;

/** Helmet overlay registered to the apparent limb of the lunar field. */
final class HorizonScan {
    private static final Vector4f CLIP = new Vector4f();
    private static final float RADIUS = 2.67F; // lunar_field.vsh at full charge
    private static final int ICE = 0xFFBFFFF5;
    private static long acquired, sample;
    private static float radius;
    private static int ticks;

    private HorizonScan() {}

    static void update(boolean fresh, int progress) {
        long now = Util.getMillis();
        if (fresh) {
            acquired = now;
            radius = 0;
        }
        sample = now;
        ticks = progress;
    }

    static void project(RenderLevelStageEvent event, BlockPos base) {
        radius = 0;
        if (base == null) return;
        var eye = event.getCamera().getPosition();
        CLIP.set((float)(base.getX() + .5 - eye.x), (float)(base.getY() + 8.5 - eye.y),
              (float)(base.getZ() + .5 - eye.z), 1).mul(event.getModelViewMatrix());
        float depth = -CLIP.z;
        if (depth <= RADIUS) return;
        CLIP.mul(event.getProjectionMatrix());
        if (CLIP.w <= 0 || Math.abs(CLIP.x) >= CLIP.w || Math.abs(CLIP.y) >= CLIP.w) return;
        radius = event.getProjectionMatrix().m11() * RADIUS / Mth.sqrt(depth * depth - RADIUS * RADIUS);
    }

    static boolean draw(GuiGraphics g, float entering) {
        if (radius <= 0) return false;
        var mc = Minecraft.getInstance();
        int w = g.guiWidth(), h = g.guiHeight();
        int cx = Math.round(w * .5F * (1 + CLIP.x / CLIP.w));
        int cy = Math.round(h * .5F * (1 - CLIP.y / CLIP.w));
        long now = Util.getMillis();
        float lock = Mth.clamp((now - acquired) / 360F, 0, 1);
        float p = entering >= 0 ? 1 : ticks == 0 ? 0 :
              (ticks - 1 + Mth.clamp((now - sample) / 50F, 0, 1)) / 30F;
        float collapse = Math.max(0, entering) / .38F;
        int r = Math.round(Mth.clamp(radius, .18F, .68F) * h * (1 - collapse * collapse));
        if (r < 8) return true;
        g.pose().pushPose();
        g.pose().translate(cx, cy, 0);
        g.pose().scale(.5F, .5F, 1);
        try (var ink = new HoloInk(g)) {
            reticle(ink, r, lock, p);
        } finally {
            g.pose().popPose();
        }
        if (p > 0) interference(g, p, collapse, now - acquired);
        if (entering >= 0) return true;
        var label = p > 0 ? HorizonClient.text("scan", (int)(p * 100)) :
              HorizonClient.text("stable", mc.options.keyShift.getTranslatedKeyMessage());
        int half = mc.font.width(label) / 2 + 6;
        int x = Mth.clamp(cx, half, Math.max(half,w-half));
        int y = Math.min(h - 46, cy + r / 2 + 11);
        g.fill(x-half,y-3,x+half,y+11,0xDC06161D);
        g.fill(x-half,y+10,x-half+Math.round(2*half*(p > 0 ? p : lock)),y+11,0xFF5CEDD9);
        g.drawCenteredString(mc.font,label,x,y,ICE);
        return true;
    }

    private static void reticle(HoloInk g, int r, float lock, float p) {
        if (p > 0) {
            float length = Mth.PI * p;
            g.arc(0, 0, r * .87F - 2, r * .87F, -Mth.HALF_PI - length, -Mth.HALF_PI + length,
                  Math.max(2, (int)(96 * p)), 0xD85AF8DE);
        }
        int edge = Math.round(r * (.83F + .36F * (1-lock) * (1-lock)));
        int arm = Math.max(6, r / 6);
        for (int sign = -1; sign <= 1; sign += 2) {
            for (int side = -1; side <= 1; side += 2) {
                int x = side * edge, y = sign * edge;
                g.fill(x, y, x - side * arm, y - sign * 3, 0xCA05212C);
                g.fill(x, y, x - side * 3, y - sign * arm, 0xCA05212C);
                g.fill(x, y, x - side * arm, y - sign, ICE);
                g.fill(x, y, x - side, y - sign * arm, ICE);
            }
        }
        // Two banks of range marks close around the field from top to bottom.
        for (int i = 0; i < 41; i++) {
            float a = (i + 2) * Mth.PI / 44;
            boolean lit = p > 0 && i <= 40 * p;
            int len = i % 5 == 0 ? 7 : 3;
            int x = Math.round((r + 5) * Mth.sin(a)), y = -Math.round((r + 5) * Mth.cos(a));
            int dx = Math.round(len * Mth.sin(a)), dy = -Math.round(len * Mth.cos(a));
            for (int side = -1; side <= 1; side += 2) {
                int color = lit ? ICE : 0xCC20515D;
                g.fill(side*x-1,y-1,side*x+2,y+2,0xA0081622);
                g.fill(side*x,y,side*x+1,y+1,color);
                if (lit || len == 7) g.fill(side*(x+dx)-1,y+dy-1,side*(x+dx)+1,y+dy+1,color);
            }
        }
        if (p > 0 && p < 1) sweep(g, r, p);
    }

    private static void sweep(HoloInk g, int r, float p) {
        // Reconstruct a sparse spherical point cloud in the wake of the probe.
        int y = Math.round((2*p-1)*r);
        int span = Math.round(Mth.sqrt(r*r-y*y));
        for (int row = -9; row <= 9; row++) {
            float v = row / 10F;
            int sy = Math.round(v*r);
            if (sy >= y) break;
            float width = r * Mth.sqrt(1-v*v);
            for (int col = -7; col <= 7; col++) {
                int sx = Math.round(width * Mth.sin(col*Mth.PI/16));
                int alpha = Math.max(62, 210 - (y-sy)*210/r);
                g.fill(sx-1,sy-1,sx+2,sy+2,(alpha << 24) | 0x53EBDD);
                if (col % 3 == 0 && row > -9) {
                    float prev = v - .1F;
                    float px = r * Mth.sqrt(1-prev*prev) * Mth.sin(col*Mth.PI/16);
                    g.line(px, prev*r, sx, sy, 1, 0x555FEBDD);
                }
            }
        }
        for (int i = 1; i <= 8; i++) {
            int dy = y - i*r/32;
            if (dy <= -r) break;
            int dx = Math.round(Mth.sqrt(r*r-dy*dy));
            g.fill(-dx,dy,dx,dy+1,((9-i)*9 << 24) | 0x39FFE6);
        }
        g.fill(-span,y-2,span,y+3,0x8650FFE2);
        g.fill(-span,y,span,y+1,ICE);
        for (int side = -1; side <= 1; side += 2) {
            int x = side*span;
            g.fill(x-2,y-3,x+2,y+4,ICE);
            g.fill(x+side*6,y,x+side*18,y+1,0xFF52E6D4);
        }
    }

    // Low-rate corrupt telemetry, confined to the visor edges. No framebuffer copies.
    private static final String[] NOISE = {
          "0xE3  07 1F", "10//0010", "F8 4C 2A", ">> 0A:7C", "01_11/10", "DA 7F 00",
          "0x19  B2", "[4F]  9D", "1?00//01", "FC 00:3E", "7A // B0", "E9:00  F1",
          "11_0?1", "FF  31  D8", "3C:01 /0", "010/11"
    };

    private static void interference(GuiGraphics gui, float p, float collapse, long age) {
        int w = gui.guiWidth(), h = gui.guiHeight();
        int band = Math.min(112, w / 5);
        if (band < 48) return;
        int frame = (int)(age / 116);
        float strength = Mth.clamp(p * 1.6F, 0, 1) * (1 - collapse);
        float burst = .5F + .5F * Mth.sin(p * 16F - 1);
        int alpha = (int)(strength * (70 + 92 * burst));
        if (alpha < 5) return;
        try (var ink = new HoloInk(gui)) {
            for (int i = 0; i < 22; i++) {
                int hash = Mth.murmurHash3Mixer(frame * 43 + i) & Integer.MAX_VALUE;
                int y = h / 7 + hash % (h * 5 / 7);
                int x = (hash >>> 11) % (band / 2);
                int len = 4 + (hash >>> 18) % (band - x - 3);
                int thick = i % 4 == 0 ? 4 + (hash & 7) : 1;
                if ((i & 1) != 0) x = w - x - len;
                ink.fill(x, y, x + len, y + thick, (alpha / 3 << 24) | 0x19DACA);
                ink.fill(x+3, y-1, x+len+3, y, (alpha << 24) | 0xB879FF);
                ink.fill(x-2, y+thick, x+len/2, y+thick+1, (alpha << 24) | 0x70FFF1);
            }
        }
        var font = Minecraft.getInstance().font;
        gui.pose().pushPose();
        gui.pose().scale(.75F, .75F, 1);
        try {
            for (int side = 0; side < 2; side++) {
                int x = side == 0 ? 12 : w * 4 / 3 - 76;
                int y = h / 3 + side * h / 3 - (int)(age % 360 / 36);
                for (int row = 0; row < 7; row++) {
                    int line = row + (int)(age / 360);
                    String data = NOISE[(line * 7 + side * 3 + (row == 3 ? frame : 0)) & 15];
                    int a = alpha * (4 - Math.abs(3-row)) / 4;
                    if (a < 5) continue;
                    int dy = y + row * 10;
                    if (row == 3) gui.drawString(font, data, x+3, dy-1, (a << 24) | 0xCC74FF, false);
                    gui.drawString(font, data, x, dy, (a << 24) | 0x88FFED, false);
                }
            }
        } finally {
            gui.pose().popPose();
        }
    }

}
