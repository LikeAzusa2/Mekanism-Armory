package dev.likeazusa2.mekanismarmory.client.machine;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.common.pump.IndustrialPump;
import mekanism.client.render.MekanismRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;

public final class RenderIndustrialPump implements BlockEntityRenderer<IndustrialPump> {
    public RenderIndustrialPump(BlockEntityRendererProvider.Context context) {}

    @Override
    public int getViewDistance() { return 32; }

    @Override
    public void render(IndustrialPump tile, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var stack = tile.window();
        if (stack.isEmpty()) return;
        var sprite = MekanismRenderer.getFluidTexture(stack, MekanismRenderer.FluidTextureType.STILL);
        if (sprite == null) return;
        int color = MekanismRenderer.getColorARGB(stack) | 0xFF000000;
        light = MekanismRenderer.calculateGlowLight(light, stack);
        var out = buffers.getBuffer(Sheets.cutoutBlockSheet());
        float bottom = 6.5F / 16;
        float top = (6.5F + stack.getAmount() * .5F) / 16;
        boolean alongX = tile.getDirection().getAxis() == net.minecraft.core.Direction.Axis.Z;
        for (int sign = -1; sign <= 1; sign += 2) {
            float side = .5F + sign * (4.53F / 16);
            float width = (alongX ? sign : -sign) * .5F / 16;
            float u = sprite.getU(.5F), v = sprite.getV(.75F);
            float end = sprite.getU(.5625F), start = sprite.getV(.75F - top + bottom);
            float rim = top - .25F / 16;
            vertex(out, pose.last(), alongX, side, .5F + width, bottom, u, v, color, light, overlay, sign);
            vertex(out, pose.last(), alongX, side, .5F - width, bottom, end, v, color, light, overlay, sign);
            vertex(out, pose.last(), alongX, side, .5F - width, rim, end, start, color, light, overlay, sign);
            vertex(out, pose.last(), alongX, side, .5F + width, rim, u, start, color, light, overlay, sign);
            // A thin reflection marks the meniscus even for dark fluid textures.
            int edge = color | 0x00999999;
            vertex(out, pose.last(), alongX, side, .5F + width, rim, u, start, edge, light, overlay, sign);
            vertex(out, pose.last(), alongX, side, .5F - width, rim, end, start, edge, light, overlay, sign);
            vertex(out, pose.last(), alongX, side, .5F - width, top, end, start, edge, light, overlay, sign);
            vertex(out, pose.last(), alongX, side, .5F + width, top, u, start, edge, light, overlay, sign);
        }
    }

    private static void vertex(VertexConsumer out, PoseStack.Pose pose, boolean x, float side, float pos, float y,
          float u, float v, int color, int light, int overlay, int sign) {
        out.addVertex(pose.pose(), x ? side : pos, y, x ? pos : side).setColor(color).setUv(u, v)
              .setOverlay(overlay).setLight(light).setNormal(pose, x ? sign : 0, 0, x ? 0 : sign);
    }
}
