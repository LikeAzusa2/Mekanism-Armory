package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.Rotor;
import java.util.function.Function;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.fluids.FluidStack;
import org.joml.Matrix4f;

/** The two tanks occupy the stepped recesses above and below the open beam channel. */
final class RotorContents {
    private static final ResourceLocation MIST = MekanismArmory.id("block/distillation/steam");
    private static final float BASE = 2.48F, STEP = 1.48F, INNER = .48F, OUTER = 1.48F;
    private final Level liquid = new Level(), gas = new Level();
    private FluidStack source = FluidStack.EMPTY;
    private ChemicalStack product = ChemicalStack.EMPTY;
    private DistillationAppearance.Liquid fluid;
    private int chemical;

    private static final class Level {
        private long start;
        private float from, target;

        float sample(int percent, long now, float partial, boolean changed) {
            float next = percent * .01F;
            if (changed || percent == 0) {
                from = target = next;
            } else if (target != next) {
                from = value(now, 0);
                target = next;
                start = now;
            }
            return value(now, partial);
        }

        private float value(long now, float partial) {
            if (from == target || now - start >= 5) return target;
            return Mth.lerp((now - start + partial) * .2F, from, target);
        }
    }

    int fluidRgb() { return fluid == null ? 0xFFFFFF : fluid.argb() & 0xFFFFFF; }
    int chemicalRgb() { return chemical; }

    void draw(Rotor rotor, Matrix4f m, VertexConsumer out, Function<ResourceLocation, TextureAtlasSprite> atlas,
          TextureAtlasSprite white, float partial, boolean near, boolean far, float phase) {
        boolean newFluid = source != rotor.liquid && !FluidStack.isSameFluidSameComponents(source, rotor.liquid);
        boolean newGas = product != rotor.gas && !ChemicalStack.isSameChemical(product, rotor.gas);
        source = rotor.liquid;
        product = rotor.gas;
        if (newFluid) fluid = source.isEmpty() ? null : DistillationAppearance.Liquid.read(source);
        if (newGas) chemical = product.isEmpty() ? 0xFFFFFF : product.getChemical().getTint() & 0xFFFFFF;
        long now = rotor.getLevel().getGameTime();
        float liquidFill = liquid.sample(rotor.liquidLevel, now, partial, newFluid);
        float gasFill = gas.sample(rotor.gasLevel, now, partial, newGas);
        if (liquidFill > 0 && fluid != null) {
            var sprite = resolve(atlas, fluid.still(), white);
            int alpha = (fluid.argb() >>> 24) * 3 / 4;
            chamber(m, out, sprite, rotor.rings, liquidFill, fluidRgb(), alpha, false, near, far);
        }
        if (gasFill > 0 && !product.isEmpty()) {
            var sprite = resolve(atlas, product.getChemical().getIcon(), white);
            chamber(m, out, sprite, rotor.rings, gasFill, chemical, 52 + Math.round(gasFill * 74), true, near, far);
            if (near && rotor.visual != 0) {
                vapor(m, out, atlas.apply(MIST), rotor.rings, phase, gasFill, product.getChemical().getColorRepresentation());
            }
        }
    }

    private static TextureAtlasSprite resolve(Function<ResourceLocation, TextureAtlasSprite> atlas,
          ResourceLocation id, TextureAtlasSprite fallback) {
        if (id == null) return fallback;
        var sprite = atlas.apply(id);
        return sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation()) ? fallback : sprite;
    }

    // One block of narrow channel, then a channel three times as wide. Volume follows tank fill.
    private static float depth(float fill) {
        float volume = fill * (1 + 3 * .84F);
        return Math.min(1, volume) + Math.max(0, volume - 1) / 3;
    }

    private static void chamber(Matrix4f m, VertexConsumer out, TextureAtlasSprite s, int rings, float fill,
          int rgb, int alpha, boolean gas, boolean near, boolean far) {
        float sign = gas ? 1 : -1;
        float y = BASE - depth(fill);
        float front = .525F, back = 2 * rings - front;
        int tint = rgb | alpha << 24;
        // At long range keep only the two open ends.
        for (int i = 0; i < 2; i++) {
            float z = i == 0 ? front : back;
            cap(m, out, s, INNER, sign * BASE, sign * Math.max(STEP, y), z, tint, gas && y >= STEP);
            if (y < STEP) cap(m, out, s, OUTER, sign * STEP, sign * y, z, tint, gas);
        }
        if (far) return;
        // Cover the glass between coils with continuous side sheets, not a mesh per window.
        if (rings > 1) {
            for (int side = -1; side <= 1; side += 2) {
                DistillationEffects.quad(m, out, s, side * INNER, sign * BASE, front, side * INNER,
                      sign * Math.max(STEP, y), back, tint);
                if (y < STEP) DistillationEffects.quad(m, out, s, side * OUTER, sign * STEP, front,
                      side * OUTER, sign * y, back, tint);
            }
        }
        float half = y < STEP ? OUTER : INNER;
        int pieces = near ? rings : Math.ceilDiv(rings, 2);
        for (int i = 0; i < pieces; i++) {
            float a = Mth.lerp((float)i / pieces, front, back);
            float b = Mth.lerp((float)(i + 1) / pieces, front, back);
            DistillationEffects.surface(m, out, s, -half, a, half, b, sign * y, gas ? rgb | (alpha / 2) << 24 : tint);
        }
    }

    private static void cap(Matrix4f m, VertexConsumer out, TextureAtlasSprite s, float radius, float y,
          float edge, float z, int tint, boolean fade) {
        float v = y < 0 ? s.getV1() : s.getV0();
        float end = s.getV(y < 0 ? 1 - Math.abs(edge-y) : Math.abs(edge-y));
        int edgeTint = fade ? (tint & 0xFFFFFF) | 0x18000000 : tint;
        DistillationEffects.vertex(m, out, -radius, y, z, s.getU0(), v, tint);
        DistillationEffects.vertex(m, out, radius, y, z, s.getU1(), v, tint);
        DistillationEffects.vertex(m, out, radius, edge, z, s.getU1(), end, edgeTint);
        DistillationEffects.vertex(m, out, -radius, edge, z, s.getU0(), end, edgeTint);
    }

    private static void vapor(Matrix4f m, VertexConsumer out, TextureAtlasSprite s, int rings, float phase,
          float fill, int color) {
        int rgb = color & 0xFFFFFF;
        float base = BASE - depth(fill);
        for (int i = 0; i < rings * 2; i++) {
            float t = Mth.frac(phase / Mth.TWO_PI + i * .37F);
            float z = 1 + 2 * (i / 2) + ((i & 1) == 0 ? -.25F : .25F);
            float r = .19F + .18F * t;
            float y = base - .24F + Math.min(.8F, BASE - base + .24F) * t;
            float x = (.1F + .52F * Mth.clamp((1.1F - y) * 3, 0, 1)) * Mth.sin(phase + i * 2.1F);
            float a = Math.min(1, Math.min(t, 1 - t) * 5) * Math.min(1, fill * 6);
            DistillationEffects.quad(m, out, s, x-r, y-r, z-.08F, x+r, Math.min(BASE,y+r), z+.08F,
                  rgb | Math.round(145 * a) << 24);
        }
    }
}
