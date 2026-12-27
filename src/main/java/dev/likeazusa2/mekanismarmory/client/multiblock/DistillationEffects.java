package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.IFluidTank;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/** Local coordinates start at the minimum corner of the 7 x 7 base. One instance per visible tower. */
public final class DistillationEffects {
    public enum Mode { HEAT, CONDENSE, BOTH }
    public static final RenderType TYPE = RenderType.entityTranslucent(TextureAtlas.LOCATION_BLOCKS);
    private static final ResourceLocation STEAM = MekanismArmory.id("block/distillation/steam");
    private static final ResourceLocation DROP = MekanismArmory.id("block/distillation/reflux");
    private static final ResourceLocation BAND = MekanismArmory.id("block/distillation/band");
    private static final ResourceLocation BANDS = MekanismArmory.id("block/distillation/bands");
    // The top tray has 7/16 of headroom. Leave 2/16 for condensation at full capacity.
    private static final float MAX_DEPTH = 5 / 16F;
    private FluidStack stored = FluidStack.EMPTY;
    private @Nullable DistillationAppearance.Liquid pool;
    private float fill, lastFill;
    private @Nullable DistillationAppearance.Liquid upperPool;
    private float upperFill, lastUpperFill;
    private float intensity, previous, speed;
    private double time;
    private @Nullable DistillationAppearance.Profile profile;

    /** Client tick only. Redrawing the same frame in another pass never advances the simulation. */
    public void tick(@Nullable DistillationAppearance.Profile next, float load, @Nullable IFluidTank condensateTank) {
        upperPool = null;
        lastUpperFill = upperFill = 0;
        updateLevel(condensateTank);
        tickEffects(next, load);
    }

    void tickPools(@Nullable DistillationAppearance.Profile next, float load, DistillationAppearance.Liquid brine,
          float brineRatio, DistillationAppearance.Liquid lithium, float lithiumRatio) {
        pool = brine;
        upperPool = lithium;
        lastFill = fill;
        fill = brineRatio;
        lastUpperFill = upperFill;
        upperFill = lithiumRatio;
        tickEffects(next, load);
    }

    private void tickEffects(@Nullable DistillationAppearance.Profile next, float load) {
        if (next == null || profile != next) {
            previous = intensity = speed = 0;
            time = 0;
            profile = next;
        }
        if (next == null) return;
        previous = intensity;
        intensity = Mth.approach(intensity, Mth.clamp(load, 0, 1), load > intensity ? .085F : .055F);
        speed = .021F + intensity * .061F;
        time += speed;
    }

    private void updateLevel(@Nullable IFluidTank tank) {
        int capacity = tank == null ? 0 : tank.getCapacity();
        int amount = capacity > 0 ? tank.getFluidAmount() : 0;
        FluidStack stack = amount > 0 ? tank.getFluid() : FluidStack.EMPTY;
        if (stack.isEmpty()) {
            stored = FluidStack.EMPTY;
            pool = null;
            lastFill = fill = 0;
            return;
        }
        lastFill = fill;
        fill = Math.min(1, amount / (float) capacity);
        if (!FluidStack.isSameFluidSameComponents(stored, stack)) {
            // Never tint liquid left in the tank with the next recipe's product.
            stored = stack.copy();
            pool = DistillationAppearance.Liquid.read(stack);
            lastFill = fill;
        }
    }

    public float fillRatio(float partialTick) {
        return Mth.lerp(Mth.clamp(partialTick, 0, 1), lastFill, fill);
    }

    private static TextureAtlasSprite sprite(ResourceLocation id) {
        return Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS).apply(id);
    }

    /** Submit once after frustum culling. The caller owns the shared buffer and the translated pose. */
    public void draw(PoseStack pose, MultiBufferSource buffers, int layers, Mode mode, float distanceSquared,
          float yaw, float partialTick) {
        if (layers < 1 || layers > 10 || distanceSquared >= 96 * 96) return;
        float power = Mth.lerp(partialTick, previous, intensity);
        boolean near = distanceSquared < 24 * 24;
        boolean far = distanceSquared >= 48 * 48;
        float depth = far ? 0 : MAX_DEPTH * fillRatio(partialTick);
        float upper = far ? 0 : MAX_DEPTH * Mth.lerp(partialTick, lastUpperFill, upperFill);
        int boundary = upper <= 0 ? layers : depth <= 0 ? 0 : layers == 1 ? (depth >= upper ? 1 : 0) : (layers + 1) / 2;
        if (depth <= 0 && upper <= 0 && (profile == null || power <= .001F)) return;
        var out = buffers.getBuffer(TYPE);
        var matrix = pose.last().pose();
        if (depth > 0 && pool != null) {
            drawPool(matrix, out, pool, 1, boundary, depth, near);
        }
        if (upper > 0 && upperPool != null) {
            drawPool(matrix, out, upperPool, boundary + 1, layers, upper, near);
        }
        if (profile == null || power <= .001F) return;
        float fade = Mth.clamp((96 * 96 - distanceSquared) / (96 * 96 - 80 * 80F), 0, 1);
        double phase = time + speed * partialTick;
        var band = sprite(near ? BAND : BANDS);
        var liquid = profile.condensate();
        var drop = far ? null : sprite(DROP);
        var flow = near ? sprite(liquid.flowing()) : null;
        float wet = power * (liquid.argb() >>> 24) / 255F;
        int split = (layers + 1) / 2;
        for (int i = 1; i <= layers; i++) {
            boolean cool = mode == Mode.CONDENSE || mode == Mode.BOTH && i > split;
            boolean lit = mode == Mode.BOTH || layers == 1 || (i > split) == cool;
            float top = i + 9 / 16F;
            if (lit && (near || i == 1 || i == split + 1)) {
                int color = tint(cool ? 0x86E0FF : 0xFFBB4E, fade * power * .92F);
                for (int side = 0; side < 4; side++) {
                    if (near) wall(matrix, out, band, side, 3.5F, top - .096F, 5, .067F, .018F, color);
                    else bandColumn(matrix, out, band, side, top - .596F, i == 1 ? split : layers - split, color);
                }
            }
            if (far) continue;
            // A film on the inside of the window gathers into drops between successive trays.
            float liquidHeight = i <= boundary ? depth : upper;
            float gap = (i == layers ? .4375F : .8125F) - liquidHeight;
            top += liquidHeight;
            for (int side = 0; side < 4; side++) {
                int lanes = near ? 3 : 1;
                for (int lane = 0; lane < lanes; lane++) {
                    int index = (lane + 1) % 3;
                    int seed = i * 113 + side * 71 + index * 293;
                    float scatter = ((seed * seed * 137) & 1023) / 1024F;
                    float x = 1.16F + index * 1.59F + scatter * 1.35F;
                    double p = phase * (.63 + .38 * scatter) + .27 * i + .37 * side + .63 * lane + scatter;
                    float f = (float) (p - Math.floor(p));
                    float length = gap * (.28F + .42F * scatter);
                    float y = top + gap - length / 2 - (gap - length) * f * f;
                    float alpha = wet * Math.min(1, Math.min(f, 1 - f) * 5);
                    if (flow != null) wall(matrix, out, flow, side, x, y, .057F, length, .038F, tint(liquid.argb(), alpha * .8F));
                    wall(matrix, out, drop, side, x, y, .198F, length, .052F, tint(liquid.argb(), alpha));
                }
            }
        }
        if (far) return;
        // Drain the last shallow gap between the lowest tray and the base.
        for (int side = 0; side < 4; side++) {
            double p = phase * .86 + side * .31;
            float f = (float) (p - Math.floor(p));
            wall(matrix, out, drop, side, 2 + side * .73F, 1.28F - .18F * f * f, .16F, .18F, .052F,
                  tint(liquid.argb(), wet * Math.min(1, Math.min(f, 1 - f) * 5)));
        }
        var mist = sprite(STEAM);
        float cos = Mth.cos(yaw * Mth.DEG_TO_RAD), sin = Mth.sin(yaw * Mth.DEG_TO_RAD);
        int rgb = blendWhite(profile.feed().argb());
        int count = (layers + 1) * (near ? 5 : 2);
        for (int j = 0; j < count; j++) {
            double progress = (double) j / count + phase / (layers + 1);
            float h = (float) (progress - Math.floor(progress)) * (layers + 1);
            float a = (float) (h * 4.1 - phase * 2.3 % (2 * Math.PI)) + (j % 2) * 1.7F;
            float x = 3.5F + .14F * Mth.cos(a), z = 3.5F + .14F * Mth.sin(a);
            float width = .338F + .064F * Mth.sin(a + j);
            float alpha = power * Math.min(1, Math.min(h, layers + 1 - h) * 2.5F);
            quad(matrix, out, mist, x - cos * width, h + .6F, z - sin * width,
                  x + cos * width, h + 1.4F, z + sin * width, tint(rgb, alpha * .72F));
        }
    }

    private static void drawPool(Matrix4f m, VertexConsumer out, DistillationAppearance.Liquid fluid,
          int start, int layers, float depth, boolean near) {
        var texture = sprite(fluid.still());
        float alpha = (fluid.argb() >>> 24) / 255F * Math.min(1, depth * 64);
        int topColor = tint(fluid.argb(), .50F * alpha);
        int sideColor = tint(fluid.argb(), .64F * alpha);
        for (int i = start; i <= layers; i++) {
            float bottom = i + 9 / 16F;
            float y = bottom + depth;
            // Leave the central steam passage open, even on full trays.
            surface(m, out, texture, 1, 1, 6, 3, y, topColor);
            surface(m, out, texture, 1, 4, 6, 6, y, topColor);
            surface(m, out, texture, 1, 3, 3, 4, y, topColor);
            surface(m, out, texture, 4, 3, 6, 4, y, topColor);
            for (int side = 0; side < 4; side++) {
                wall(m, out, texture, side, 3.5F, bottom + depth / 2, 5, depth, 0, sideColor);
                if (near) wall(m, out, texture, side, 3.5F, bottom + depth / 2, 1, depth, -2, sideColor);
            }
        }
    }

    private static int blendWhite(int argb) {
        return 0xBFBFBF + ((argb & 0xFCFCFC) >>> 2);
    }

    private static int tint(int rgb, float alpha) {
        return (rgb & 0xFFFFFF) | (int) (alpha * 255) << 24;
    }

    // Both halves have at most five evenly spaced bands. Crop unused rows rather than stretching.
    private static void bandColumn(Matrix4f m, VertexConsumer out, TextureAtlasSprite s, int side, float y, int rows, int color) {
        float plane = side < 2 ? .982F : 6.018F;
        boolean alongX = (side & 1) == 0;
        float x = alongX ? 1 : plane, z = alongX ? plane : 1;
        float x2 = alongX ? 6 : plane, z2 = alongX ? plane : 6;
        float v = s.getV(rows / 5F);
        vertex(m, out, x, y, z, s.getU0(), v, color);
        vertex(m, out, x2, y, z2, s.getU1(), v, color);
        vertex(m, out, x2, y + rows, z2, s.getU1(), s.getV0(), color);
        vertex(m, out, x, y + rows, z, s.getU0(), s.getV0(), color);
    }

    private static void wall(Matrix4f m, VertexConsumer out, TextureAtlasSprite s, int side, float x, float y,
          float width, float height, float inset, int color) {
        float start = x - width / 2, end = x + width / 2, plane = side < 2 ? 1 - inset : 6 + inset;
        boolean alongX = (side & 1) == 0;
        quad(m, out, s, alongX ? start : plane, y - height / 2, alongX ? plane : start,
              alongX ? end : plane, y + height / 2, alongX ? plane : end, color);
    }

    static void quad(Matrix4f m, VertexConsumer out, TextureAtlasSprite s, float x, float y, float z,
          float x2, float y2, float z2, int color) {
        vertex(m, out, x, y, z, s.getU0(), s.getV1(), color);
        vertex(m, out, x2, y, z2, s.getU1(), s.getV1(), color);
        vertex(m, out, x2, y2, z2, s.getU1(), s.getV0(), color);
        vertex(m, out, x, y2, z, s.getU0(), s.getV0(), color);
    }

    static void surface(Matrix4f m, VertexConsumer out, TextureAtlasSprite s, float x, float z,
          float x2, float z2, float y, int color) {
        vertex(m, out, x, y, z, s.getU0(), s.getV0(), color);
        vertex(m, out, x, y, z2, s.getU0(), s.getV1(), color);
        vertex(m, out, x2, y, z2, s.getU1(), s.getV1(), color);
        vertex(m, out, x2, y, z, s.getU1(), s.getV0(), color);
    }

    static void vertex(Matrix4f m, VertexConsumer out, float x, float y, float z, float u, float v, int color) {
        out.addVertex(m, x, y, z).setColor(color).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY)
              .setLight(LightTexture.FULL_BRIGHT).setNormal(0, 1, 0);
    }
}
