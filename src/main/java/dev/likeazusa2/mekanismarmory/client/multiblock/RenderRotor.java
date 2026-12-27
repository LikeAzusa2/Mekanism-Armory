package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.Rotor;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;

final class RenderRotor implements BlockEntityRenderer<Rotor> {
    private static final ResourceLocation LIGHT = MekanismArmory.id("block/phase_rotary_light");
    private static final ResourceLocation RING = MekanismArmory.id("block/phase_rotary_ring");
    private static final ResourceLocation ARCS = MekanismArmory.id("block/phase_rotary_arcs");
    private final WeakHashMap<Rotor, Motion> motions = new WeakHashMap<>();

    private static final class Motion {
        final RotorContents contents = new RotorContents();
        long last;
        double phase;
        float sample(Rotor rotor, float partial) {
            long now = rotor.getLevel().getGameTime();
            double speed = .048 + .009 * (rotor.visual & 31);
            if ((rotor.visual & 32) != 0) speed = -speed;
            if (last != now) {
                phase = (phase + Math.clamp(now - last, 0, 4) * speed) % (Math.PI * 2);
                last = now;
            }
            return (float)(phase + partial * speed);
        }
    }

    private static Direction axis(Rotor rotor) {
        return rotor.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
    }
    @Override public int getViewDistance() { return 112; }
    @Override public AABB getRenderBoundingBox(Rotor rotor) {
        var axis = axis(rotor);
        return new AABB(rotor.getBlockPos()).expandTowards(axis.getStepX()*2*rotor.rings,7,axis.getStepZ()*2*rotor.rings)
              .inflate(axis.getStepX() == 0 ? 3 : 0,0,axis.getStepZ() == 0 ? 3 : 0);
    }

    @Override public void render(Rotor rotor, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        boolean running = rotor.visual != 0 && !rotor.liquid.isEmpty() && !rotor.gas.isEmpty();
        if (rotor.rings == 0 || !running && rotor.liquidLevel == 0 && rotor.gasLevel == 0) {
            if (!motions.isEmpty()) motions.remove(rotor);
            return;
        }
        var mc = Minecraft.getInstance();
        double distance = getRenderBoundingBox(rotor).distanceToSqr(mc.gameRenderer.getMainCamera().getPosition());
        if (distance >= 96 * 96) return;
        var motion = motions.computeIfAbsent(rotor, k -> new Motion());
        float phase = running ? motion.sample(rotor, partial) : 0;
        boolean near = distance < 24 * 24, far = distance >= 52 * 52;
        var atlas = mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        var sprite = atlas.apply(LIGHT);
        var out = buffers.getBuffer(DistillationEffects.TYPE);
        pose.pushPose();
        pose.translate(.5,4.5,.5);
        pose.mulPose(Axis.YP.rotationDegrees(-axis(rotor).toYRot()));
        var m = pose.last().pose();
        motion.contents.draw(rotor, m, out, atlas, sprite, partial, near, far, phase);
        if (!running) {
            pose.popPose();
            return;
        }
        float end = 2 * rotor.rings - .36F;
        int fluid = motion.contents.fluidRgb(), gas = motion.contents.chemicalRgb();
        int glow = 0x808080 + ((gas & 0xFEFEFE) >>> 1);
        for (int i = 0; i < 8; i++) {
            float angle = i * Mth.TWO_PI / 8;
            band(m,out,sprite,angle,angle + Mth.TWO_PI / 8,.11F,.11F,.36F,end,glow | 0xE0000000);
            if (!far) band(m,out,sprite,angle,angle + Mth.TWO_PI / 8,.26F,.26F,.36F,end,fluid | 0x46000000);
        }
        if (!far) {
            int steps = rotor.rings * (near ? 20 : 10);
            for (int strand = 0; strand < 2; strand++) {
                float a = phase + strand * Mth.PI;
                for (int i = 0; i < steps; i++) {
                    float b = a + Mth.TWO_PI * rotor.rings / steps;
                    float z = .4F + (end - .4F) * i / steps;
                    float z2 = .4F + (end - .4F) * (i+1) / steps;
                    strip(m,out,sprite,a,b,.68F,.78F,z,z2,(strand == 0 ? fluid : gas) | 0xBD000000);
                    a = b;
                }
            }
        }
        // The rings are planar. Keep their depth and tint, but sort one quad per layer at a distance.
        var rim = near ? null : atlas.apply(RING);
        var arcs = near || far ? null : atlas.apply(ARCS);
        for (int ring = 0; ring < rotor.rings; ring++) {
            float z = ring * 2 + 1;
            if (!near) {
                DistillationEffects.quad(m,out,rim,-1.6F,-1.6F,z,1.6F,1.6F,z,fluid | 0x90000000);
                if (arcs != null) arcLayer(m,out,arcs,phase + ring * .7F,z,gas | 0xD0000000);
                continue;
            }
            int segments = 32;
            for (int i = 0; i < segments; i++) {
                float a = i * Mth.TWO_PI / segments + phase + ring * .7F;
                float b = a + Mth.TWO_PI / segments;
                strip(m,out,sprite,a,b,1.44F,1.49F,z,z,fluid | 0x90000000);
                if (i % (segments/4) < segments/8) {
                    strip(m,out,sprite,a,b,1.25F,1.36F,z,z,gas | 0xD0000000);
                }
            }
            for (int i = 0; i < 9; i++) {
                float a = phase + i * 2.4F + ring * .73F;
                float t = Mth.frac(phase / Mth.TWO_PI + i / 9F + ring * .19F);
                float r = .19F + 1.38F * t;
                strip(m,out,sprite,a,a+.075F/r,r,r+.105F,z-.14F,z-.11F,glow | 0xEB000000);
            }
        }
        pose.popPose();
    }

    private static void arcLayer(Matrix4f m, VertexConsumer out, TextureAtlasSprite sprite, float angle, float z, int color) {
        float cos = 1.6F * Mth.cos(angle), sin = 1.6F * Mth.sin(angle);
        float x = cos - sin, y = cos + sin;
        DistillationEffects.vertex(m, out, -x, -y, z, sprite.getU0(), sprite.getV1(), color);
        DistillationEffects.vertex(m, out,  y, -x, z, sprite.getU1(), sprite.getV1(), color);
        DistillationEffects.vertex(m, out,  x,  y, z, sprite.getU1(), sprite.getV0(), color);
        DistillationEffects.vertex(m, out, -y,  x, z, sprite.getU0(), sprite.getV0(), color);
    }

    private static void strip(Matrix4f m, VertexConsumer out, TextureAtlasSprite sprite, float a, float b,
          float r1, float r2, float z1, float z2, int color) {
        point(m,out,sprite,a,r1,z1,color);
        point(m,out,sprite,b,r1,z2,color);
        point(m,out,sprite,b,r2,z2,color);
        point(m,out,sprite,a,r2,z1,color);
    }

    private static void band(Matrix4f m, VertexConsumer out, TextureAtlasSprite sprite, float a, float b,
          float r1, float r2, float z1, float z2, int color) {
        point(m,out,sprite,a,r1,z1,color);
        point(m,out,sprite,b,r1,z1,color);
        point(m,out,sprite,b,r2,z2,color);
        point(m,out,sprite,a,r2,z2,color);
    }

    private static void point(Matrix4f m, VertexConsumer out, TextureAtlasSprite sprite, float a, float r, float z, int color) {
        out.addVertex(m, r * Mth.cos(a), r * Mth.sin(a), z).setColor(color).setUv(sprite.getU(.5F),sprite.getV(.5F))
              .setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightTexture.FULL_BRIGHT).setNormal(0,1,0);
    }
}
