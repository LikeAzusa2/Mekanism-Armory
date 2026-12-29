package dev.likeazusa2.mekanismarmory.client.codex;

import com.mojang.math.Axis;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Set;
import net.minecraft.client.renderer.MultiBufferSource;
import dev.likeazusa2.mekanismarmory.common.multiblock.CodexPlan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Page-scoped baked mesh. No fake level, ticking block entities, framebuffer or shader pack hooks. */
public final class BlueprintMesh {
    private record Part(BlockPos pos, List<BakedQuad> faces) {}
    private final List<Part> solid = new ArrayList<>(), glass = new ArrayList<>();
    private final BakedModel generation = Minecraft.getInstance().getModelManager().getMissingModel();
    private final List<BlockPos> positions;
    private float previousYaw = Float.NaN, previousPitch;
    private float minX, minY, maxX, maxY;


    public boolean current() { return generation == Minecraft.getInstance().getModelManager().getMissingModel(); }

    public BlueprintMesh(CodexPlan plan, int layer) {
        var models = Minecraft.getInstance().getBlockRenderer();
        var world = new HashMap<BlockPos, BlockState>();
        for (var cell : plan.cells) {
            if (layer == 0 || cell.pos().getY() - plan.min.getY() + 1 == layer) world.put(cell.pos(), cell.state());
        }
        var random = RandomSource.create(42);
        for (var cell : world.entrySet()) {
            var state = cell.getValue();
            var pos = cell.getKey();
            var model = models.getBlockModel(state);
            var quads = new ArrayList<BakedQuad>();
            for (var side : Direction.values()) {
                var adjacent = world.get(pos.relative(side));
                if (adjacent != null && (adjacent.canOcclude() || adjacent.is(state.getBlock()) && !state.canOcclude())) continue;
                random.setSeed(42);
                quads.addAll(model.getQuads(state, side, random, ModelData.EMPTY, null));
            }
            random.setSeed(42);
            quads.addAll(model.getQuads(state, null, random, ModelData.EMPTY, null));
            if (!quads.isEmpty()) {
                boolean window = state.getBlock().getDescriptionId().contains("glass");
                (window ? glass : solid).add(new Part(pos, quads));
            }
        }
        positions = List.copyOf(world.keySet());
    }

    // Fit the selected cells, not their usually much larger circum-sphere. Re-evaluate only on rotation.
    private void fit(float yaw, float pitch) {
        if (yaw == previousYaw && pitch == previousPitch) return;
        previousYaw = yaw;
        previousPitch = pitch;
        float sy = (float)Math.sin(Math.toRadians(yaw)), cy = (float)Math.cos(Math.toRadians(yaw));
        float sx = (float)Math.sin(Math.toRadians(pitch)), cx = (float)Math.cos(Math.toRadians(pitch));
        float ex = .5F * (Math.abs(sy) + Math.abs(cy));
        float ey = .5F * Math.abs(cx) + Math.abs(sx) * ex;
        minX = minY = Float.POSITIVE_INFINITY;
        maxX = maxY = Float.NEGATIVE_INFINITY;
        for (var cell : positions) {
            float x = cell.getX()+.5F, y = cell.getY()+.5F, z = cell.getZ()+.5F;
            float u = cy*x + sy*z;
            float v = cx*y - sx*(cy*z - sy*x);
            minX = Math.min(minX, u-ex);
            minY = Math.min(minY, v-ey);
            maxX = Math.max(maxX, u+ex);
            maxY = Math.max(maxY, v+ey);
        }
    }

    void draw(GuiGraphics g, float x, float y, int width, int height, float yaw, float pitch, float zoom) {
        if (positions.isEmpty()) return;
        fit(yaw, pitch);
        var pose = g.pose();
        float scale = Math.min((width-8)/(maxX-minX), (height-6)/(maxY-minY)) * zoom;
        var transform = pose.last().pose();
        g.flush();
        g.enableScissor(Math.round(transform.m30()+transform.m00()*(x-width*.5F)),
              Math.round(transform.m31()+transform.m11()*(y-height*.5F)),
              Math.round(transform.m30()+transform.m00()*(x+width*.5F)),
              Math.round(transform.m31()+transform.m11()*(y+height*.5F)));
        pose.pushPose();
        try {
            pose.translate(x - (minX+maxX)*scale*.5F, y + (minY+maxY)*scale*.5F, 80);
            // Keep depth inside this panel even when a long cell is viewed end-on at maximum zoom.
            pose.last().pose().scale(1, 1, Math.min(1, 2 / scale));
            pose.scale(scale, -scale, scale);
            pose.mulPose(Axis.XP.rotationDegrees(pitch));
            pose.mulPose(Axis.YP.rotationDegrees(yaw));
            emit(g, solid, RenderType.entityCutout(TextureAtlas.LOCATION_BLOCKS), 1);
            emit(g, glass, RenderType.entityTranslucentCull(TextureAtlas.LOCATION_BLOCKS), .72F);
        } finally {
            pose.popPose();
            g.disableScissor();
        }
    }

    /** One sorted atlas batch. Only the projection tick touches the world. */
    public void project(PoseStack pose, MultiBufferSource.BufferSource buffers, boolean pinned,
          Set<BlockPos> empty, Set<BlockPos> focus) {
        if (pinned && empty.isEmpty()) return;
        RenderType type = RenderType.entityTranslucentCull(TextureAtlas.LOCATION_BLOCKS);
        var consumer = buffers.getBuffer(type);
        projectParts(pose, consumer, solid, pinned, empty, focus, .39F);
        projectParts(pose, consumer, glass, pinned, empty, focus, .29F);
        buffers.endBatch(type);
    }

    private static void projectParts(PoseStack pose, VertexConsumer consumer, List<Part> parts, boolean pinned,
          Set<BlockPos> empty, Set<BlockPos> focus, float alpha) {
        for (var part : parts) {
            var p = part.pos;
            if (pinned && !empty.contains(p)) continue;
            boolean active = pinned && focus.contains(p);
            pose.pushPose();
            pose.translate(p.getX(), p.getY(), p.getZ());
            for (var face : part.faces) {
                consumer.putBulkData(pose.last(), face, active ? .55F : .83F, 1, active ? .8F : 1,
                      active ? .65F : pinned ? alpha * .52F : alpha, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, false);
            }
            pose.popPose();
        }
    }

    private static void emit(GuiGraphics g, List<Part> parts, RenderType type, float alpha) {
        if (parts.isEmpty()) return;
        var consumer = g.bufferSource().getBuffer(type);
        var pose = g.pose();
        for (var part : parts) {
            var p = part.pos;
            pose.pushPose();
            pose.translate(p.getX(), p.getY(), p.getZ());
            for (var face : part.faces) {
                consumer.putBulkData(pose.last(), face, 1, 1, 1, alpha, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, false);
            }
            pose.popPose();
        }
        g.bufferSource().endBatch(type);
    }
}
