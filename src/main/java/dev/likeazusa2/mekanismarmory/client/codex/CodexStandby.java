package dev.likeazusa2.mekanismarmory.client.codex;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/** Pixel coordinates on the tablet's 96 x 64 face. One batch, no world particles or framebuffer reads. */
final class CodexStandby {
    private static final ResourceLocation FACE = MekanismArmory.id("textures/item/field_codex_body.png");
    private static final boolean IRIS = net.neoforged.fml.ModList.get().isLoaded("iris");
    private static final float GLASS = .029F;

    private CodexStandby() {}

    static void draw(PoseStack pose, MultiBufferSource buffers, long now, boolean hand) {
        // Iris may defer translucent hand geometry until after the opaque item.
        // Keep the moving pixels in its solid hand pass, without a full-screen layer.
        boolean solid = IRIS && hand;
        // The item atlas is a fixed buffer. Submit the opaque LCD before its
        // emissive pass so the model cannot paint over the moving traces.
        if (!solid && buffers instanceof MultiBufferSource.BufferSource source) {
            source.endBatch(Sheets.translucentCullBlockSheet());
            source.endBatch(Sheets.translucentItemSheet());
        }
        var out = buffers.getBuffer(solid ? RenderType.entityCutoutNoCull(FACE) : RenderType.entityTranslucentEmissive(FACE));
        var matrix = pose.last();
        // Two pulses feed the emblem, with a short tail confined to the etched traces.
        float cycle = now % 2800L / 2800F;
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 8; i++) {
                float t = (cycle - .035F * i) / .69F;
                if (t <= 0 || t >= 1) continue;
                float x = side * (33 - 16 * t);
                int a = (int) ((240 - 27 * i) * Math.min(1, Math.min(t, 1-t) * 9));
                quad(out, matrix, solid, x, .5F, 1.45F, 1, a);
                if (!solid && i == 0) quad(out, matrix, solid, x, .5F, 3, 2.5F, a / 5);
            }
            // Opposing arcs on the existing ring, moving together in the plane of the screen.
            for (int i = 0; i < 9; i++) {
                float angle = (now % 8400L / 8400F - .01F * i) * Mth.TWO_PI;
                float x = side * 14.6F * Mth.cos(angle), y = side * 14.6F * Mth.sin(angle);
                quad(out, matrix, solid, x, y, 1, 1, 210 - 22 * i);
            }
        }
        if (solid) return;
        // Re-sample the actual display for a subtle, slowly breathing backlight.
        float a = .52F + .14F * Mth.sin(cycle * Mth.TWO_PI - 2.9F);
        vertex(out,matrix,-44,22,.03125F,.078125F,(int)(255*a),0xffffff,GLASS-.0008F);
        vertex(out,matrix,-44,-22,.03125F,.421875F,(int)(255*a),0xffffff,GLASS-.0008F);
        vertex(out,matrix,44,-22,.71875F,.421875F,(int)(255*a),0xffffff,GLASS-.0008F);
        vertex(out,matrix,44,22,.71875F,.078125F,(int)(255*a),0xffffff,GLASS-.0008F);
    }

    private static void quad(VertexConsumer out, PoseStack.Pose pose, boolean solid, float x, float y, float w, float h, int alpha) {
        float u = 114.5F / 128F, v = 20.5F / 128F;
        int color = 0x78ffca;
        if (solid) {
            if (alpha < 32) return;
            color = (alpha / 2 << 16) | (alpha << 8) | (alpha * 4 / 5);
            alpha = 255;
        }
        vertex(out,pose,x-w/2,y+h/2,u,v,alpha,color,GLASS);
        vertex(out,pose,x-w/2,y-h/2,u,v,alpha,color,GLASS);
        vertex(out,pose,x+w/2,y-h/2,u,v,alpha,color,GLASS);
        vertex(out,pose,x+w/2,y+h/2,u,v,alpha,color,GLASS);
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose pose, float x, float y, float u, float v, int a, int color, float z) {
        out.addVertex(pose.pose(),x/96F,y/96F,z).setColor(a << 24 | color).setUv(u,v)
              .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(pose,0,0,1);
    }
}
