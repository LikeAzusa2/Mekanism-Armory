package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.common.multiblock.*;
import mekanism.client.render.tileentity.MultiblockTileEntityRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.phys.Vec3;

/** One interior field per formed controller. Mechanical parts remain native, depth-occluding block geometry. */
public final class RenderArmoryMultiblock extends MultiblockTileEntityRenderer<ArmoryMultiblockData, ArmoryMultiblockTile> {
    public RenderArmoryMultiblock(BlockEntityRendererProvider.Context context) { super(context); }
    @Override protected String getProfilerSection() { return "armory_industrial_field"; }
    @Override protected void render(ArmoryMultiblockTile tile, ArmoryMultiblockData data, float partial, PoseStack poses,
          MultiBufferSource buffers, int light, int overlay, ProfilerFiller profiler) {
        float intensity = Mth.lerp(partial, tile.previousEffect, tile.effect);
        if (intensity <= 0.001F || data.getBounds() == null) return;
        if (data.kind == MegastructureKind.CORONA) {
            CoronaField.submit(data, tile.getBlockPos(), intensity, tile.coronaIgnition(partial));
            return;
        }
        Vec3 center = Vec3.atCenterOf(data.getMinPos()).add(Vec3.atLowerCornerOf(data.getMaxPos().subtract(data.getMinPos())).scale(0.5));
        Vec3 local = center.subtract(Vec3.atLowerCornerOf(tile.getBlockPos()));
        double time = tile.getLevel().getGameTime() + partial;
        int color = data.kind.color;
        boolean lunar = tile.isLunarArray();
        poses.pushPose();
        poses.translate(local.x, local.y, local.z);
        try {
            if (lunar) {
                LunarGravity.submit(center, local, time, intensity);
                return;
            }
            if (data.kind == MegastructureKind.FUSION) {
                float ignition = data.status == ArmoryMultiblockData.Status.IGNITING.ordinal()
                      ? 0.35F + 0.65F * data.ignitionTicks / 200F : 1F;
                poses.pushPose();
                float scale = 0.65F + 0.35F * ignition;
                poses.scale(scale, scale, scale);
                poses.mulPose(Axis.YP.rotation((float)time * 0.006F));
                IndustrialFieldMesh.TORUS.draw(buffers.getBuffer(IndustrialFieldMaterial.field(data.kind)), poses.last(), intensity * ignition, false);
                poses.popPose();
            } else if (data.kind == MegastructureKind.SYNTHESIS) {
                poses.pushPose();
                // Positive local X follows the slot order (world +Z in a rotated array).
                if (data.rotated) poses.mulPose(Axis.YP.rotationDegrees(-90));
                IndustrialFieldMesh.TUBE.draw(buffers.getBuffer(IndustrialFieldMaterial.field(data.kind)), poses.last(), intensity, false);
                if (data.focusCoilMask() != 0) {
                    focusingArcs(buffers.getBuffer(IndustrialFieldMaterial.packets()), poses.last(), data.focusCoilMask(), data.rotated, time, intensity);
                }
                poses.popPose();
            } else {
                poses.pushPose();
                float size = (0.39F + 0.018F * (float)Math.sin(time * 0.045)) * intensity;
                poses.scale(size, size, size);
                IndustrialFieldMesh.SPHERE.draw(buffers.getBuffer(IndustrialFieldMaterial.singularity()), poses.last(), intensity, false);
                poses.popPose();
                poses.pushPose();
                poses.mulPose(Axis.ZP.rotationDegrees(15));
                IndustrialFieldMesh.DISK.draw(buffers.getBuffer(IndustrialFieldMaterial.field(data.kind)), poses.last(), intensity, true);
                poses.popPose();
            }
            var out = buffers.getBuffer(IndustrialFieldMaterial.packets());
            for (var entry : data.kind.internals(data.rotated).entrySet()) {
                if (entry.getValue().role() == StructurePart.CORE) continue;
                Vec3 start = Vec3.atCenterOf(data.getMinPos().offset(entry.getKey())).subtract(center);
                start = start.add(Vec3.atLowerCornerOf(entry.getValue().facing().getNormal()).scale(0.45));
                // Sparse packets move toward the process, rather than permanently hiding it behind spokes.
                double fraction = (time * 0.028 + entry.getKey().getX() * 0.13 + entry.getKey().getY() * 0.17) % 1;
                Vec3 end = start.normalize().scale(0.5);
                Vec3 packet = start.lerp(end, fraction);
                beam(out, poses.last(), packet, start.lerp(end, Math.min(1, fraction + 0.065)),
                      0.018, color, intensity * 0.7F);
            }
        } finally { poses.popPose(); }
    }
    // Pulse across the floor towards the beam. At most one pair of arcs per longitudinal
    // position, even with all 45 poles active. Reuse the existing depth-tested packet pass.
    private static void focusingArcs(VertexConsumer out, PoseStack.Pose pose, long mask, boolean rotated, double time, float intensity) {
        float yaw = net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera().getYRot() * Mth.DEG_TO_RAD;
        float dx = rotated ? Mth.sin(yaw) : Mth.cos(yaw);
        float dz = rotated ? -Mth.cos(yaw) : Mth.sin(yaw);
        for (int column = 0; column < SynthesisCoils.ROW; column++) {
            int x = column - SynthesisCoils.ROW / 2;
            long cells = mask & (COLUMN_MASK << column);
            if (cells == 0) continue;
            double cycle = time * 0.033 + Math.abs(x) * 0.13;
            int selected = (int) (cycle % Long.bitCount(cells));
            float phase = (float) (cycle % 1);
            int activeZ = 0;
            while (cells != 0) {
                int bit = Long.numberOfTrailingZeros(cells);
                cells &= cells - 1;
                int z = bit / SynthesisCoils.ROW - SynthesisCoils.ROWS / 2;
                if (selected-- == 0) activeZ = z;
                float pulse = 0.5F + 0.5F * Mth.cos((phase + 0.18F * Math.abs(z)) * Mth.TWO_PI);
                pole(out, pose, x, z, 0.19F, (int) ((20 + 42 * pulse) * intensity));
                pole(out, pose, x, z, 0.065F, (int) ((102 + 135 * pulse) * intensity));
            }
            float fade = intensity * Math.min(1, Math.min(phase, 1 - phase) * 8);
            for (int arm = -1; arm <= 1; arm += 2) {
                float prevX = x + arm * 0.055F, prevY = -1.49F, prevZ = activeZ, prevW = 0.014F;
                for (int i = 1; i <= 8; i++) {
                    float t = i * 0.125F;
                    float bend = 4 * t * (1 - t);
                    float px = x * (1 - 0.19F * t * t) + arm * (0.055F + 0.18F * bend);
                    float py = -1.49F + t * 1.2F;
                    float pz = activeZ * (1 - t * t) + arm * 0.12F * bend;
                    float crest = Math.max(0, 1 - Math.abs(phase - 0.8F * t - 0.1F) * 5);
                    float w = 0.017F + 0.024F * crest;
                    int alpha = (int) ((86 + 153 * crest) * fade);
                    int red = 48 + (int) (135 * crest);
                    out.addVertex(pose, prevX - prevW * dx, prevY, prevZ - prevW * dz).setColor(red, 245, 211, alpha);
                    out.addVertex(pose, prevX + prevW * dx, prevY, prevZ + prevW * dz).setColor(red, 245, 211, alpha);
                    out.addVertex(pose, px + w * dx, py, pz + w * dz).setColor(red, 245, 211, alpha);
                    out.addVertex(pose, px - w * dx, py, pz - w * dz).setColor(red, 245, 211, alpha);
                    prevX = px; prevY = py; prevZ = pz; prevW = w;
                }
            }
        }
    }

    private static final long COLUMN_MASK = SynthesisCoils.FULL / ((1L << SynthesisCoils.ROW) - 1);

    private static void pole(VertexConsumer out, PoseStack.Pose pose, int x, int z, float w, int alpha) {
        out.addVertex(pose, x - w, -1.488F, z - w).setColor(68, 240, 201, alpha);
        out.addVertex(pose, x - w, -1.488F, z + w).setColor(68, 240, 201, alpha);
        out.addVertex(pose, x + w, -1.488F, z + w).setColor(68, 240, 201, alpha);
        out.addVertex(pose, x + w, -1.488F, z - w).setColor(68, 240, 201, alpha);
    }

    private static void beam(VertexConsumer out, PoseStack.Pose pose, Vec3 start, Vec3 end, double width, int color, float alpha) {
        Vec3 direction = end.subtract(start).normalize();
        Vec3 across = direction.cross(Math.abs(direction.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize().scale(width);
        quad(out, pose, start, end, across, color, alpha);
        quad(out, pose, start, end, direction.cross(across).normalize().scale(width), color, alpha);
    }
    private static void quad(VertexConsumer out, PoseStack.Pose pose, Vec3 a, Vec3 b, Vec3 w, int color, float alpha) {
        for (Vec3 v : new Vec3[]{a.subtract(w), a.add(w), b.add(w), b.subtract(w)})
            out.addVertex(pose, (float)v.x, (float)v.y, (float)v.z).setColor(color >> 16 & 255, color >> 8 & 255, color & 255, (int)(180 * alpha));
    }
}
