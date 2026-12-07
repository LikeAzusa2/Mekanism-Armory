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
        Vec3 center = Vec3.atCenterOf(data.getMinPos()).add(Vec3.atLowerCornerOf(data.getMaxPos().subtract(data.getMinPos())).scale(0.5));
        Vec3 local = center.subtract(Vec3.atLowerCornerOf(tile.getBlockPos()));
        double time = tile.getLevel().getGameTime() + partial;
        int color = data.kind.color;
        poses.pushPose();
        poses.translate(local.x, local.y, local.z);
        try {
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
                if (data.rotated) poses.mulPose(Axis.YP.rotationDegrees(90));
                IndustrialFieldMesh.TUBE.draw(buffers.getBuffer(IndustrialFieldMaterial.field(data.kind)), poses.last(), intensity, false);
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
