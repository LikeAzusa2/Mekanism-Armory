package dev.likeazusa2.mekanismarmory.client.seed;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** Two concentric counter-rotating containment rings around a living dark-matter seed. */
public final class DarkMatterSeedRenderer extends BlockEntityWithoutLevelRenderer {
    private static final float[] CORE = sphere();
    private static DarkMatterSeedRenderer instance;
    private static boolean missingReported;

    private DarkMatterSeedRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    public static DarkMatterSeedRenderer get() {
        if (instance == null) instance = new DarkMatterSeedRenderer();
        return instance;
    }

    static void resetMissingReport() { missingReported = false; }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Minecraft mc = Minecraft.getInstance();
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        // Bounded game clock keeps long-running worlds smooth; no state belongs to an ItemStack.
        float ticks = mc.level == null ? (Util.getMillis() % 1_200_000L) / 50F : (mc.level.getGameTime() % 24_000L) + partial;
        float pulse = 0.78F + 0.22F * Mth.sin(ticks * Mth.TWO_PI / 80F);
        if (DarkMatterSeedModels.housing() == null || DarkMatterSeedModels.emission().isEmpty()) {
            if (!missingReported) {
                missingReported = true;
                LogUtils.getLogger().error("Missing dark matter seed containment models");
            }
            mc.getItemRenderer().renderModelLists(mc.getModelManager().getMissingModel(), stack, light, overlay, pose,
                  buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS)));
            return;
        }
        pose.pushPose();
        try {
            pose.translate(0.5, 0.5, 0.5);
            ring(stack, pose, buffers, light, overlay, ticks * 0.60F, 24, 1, pulse);
            ring(stack, pose, buffers, light, overlay, -ticks * 0.90F, 104, 0.75F, pulse);
            pose.pushPose();
            try {
                pose.mulPose(Axis.YP.rotationDegrees(ticks * 0.15F));
                float radius = 0.221F + 0.004F * Mth.sin(ticks * Mth.TWO_PI / 80F);
                pose.scale(radius, radius, radius);
                VertexConsumer out = buffers.getBuffer(DarkMatterSeedMaterial.core());
                // Blue encodes fog eligibility, so GUI coordinates never enter world fog.
                int fog = context == ItemDisplayContext.GUI ? 0 : 255;
                for (int i = 0; i < CORE.length; i += 5) {
                    out.addVertex(pose.last(), CORE[i], CORE[i + 1], CORE[i + 2])
                          .setUv(CORE[i + 3], CORE[i + 4]).setColor(255, 255, fog, 255);
                }
            } finally { pose.popPose(); }
        } finally { pose.popPose(); }
    }

    private static void ring(ItemStack stack, PoseStack pose, MultiBufferSource buffers, int light, int overlay,
          float angle, float tilt, float scale, float pulse) {
        pose.pushPose();
        try {
            pose.mulPose(Axis.YP.rotationDegrees(angle));
            pose.mulPose(Axis.XP.rotationDegrees(tilt));
            pose.mulPose(Axis.ZP.rotationDegrees(angle * 0.55F));
            pose.scale(scale, scale, scale);
            pose.translate(-0.5, -0.5, -0.5);
            Minecraft.getInstance().getItemRenderer().renderModelLists(DarkMatterSeedModels.housing(), stack, light, overlay, pose,
                  buffers.getBuffer(RenderType.entityCutoutNoCull(TextureAtlas.LOCATION_BLOCKS)));
            VertexConsumer glow = buffers.getBuffer(RenderType.entityTranslucentEmissive(TextureAtlas.LOCATION_BLOCKS));
            for (var quad : DarkMatterSeedModels.emission()) {
                glow.putBulkData(pose.last(), quad, pulse, pulse, pulse, 1F, LightTexture.FULL_BRIGHT, overlay, true);
            }
        } finally { pose.popPose(); }
    }

    /** Immutable sphere, cached once. No per-frame texture, mesh, or random allocation. */
    private static float[] sphere() {
        int columns = 32, rows = 16, offset = 0;
        float[] vertices = new float[columns * rows * 4 * 5];
        int[] du = {0, 1, 1, 0}, dv = {0, 0, 1, 1};
        for (int x = 0; x < columns; x++) for (int y = 0; y < rows; y++) for (int corner = 0; corner < 4; corner++) {
            float u = (x + du[corner]) / (float) columns, v = (y + dv[corner]) / (float) rows;
            double a = u * Math.PI * 2, b = (v - 0.5) * Math.PI;
            vertices[offset++] = (float) (Math.cos(a) * Math.cos(b));
            vertices[offset++] = (float) Math.sin(b);
            vertices[offset++] = (float) (Math.sin(a) * Math.cos(b));
            vertices[offset++] = u;
            vertices[offset++] = v;
        }
        return vertices;
    }
}
