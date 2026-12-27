package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Tower;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.phys.AABB;

final class RenderTower implements BlockEntityRenderer<Tower> {
    private final WeakHashMap<Tower, Visual> cache = new WeakHashMap<>();

    private static final class Visual {
        final DistillationEffects fx = new DistillationEffects();
        final DistillationAppearance appearance = new DistillationAppearance();
        DistillationAppearance.Liquid lower, upper;
        long lastTick = Long.MIN_VALUE;
        net.neoforged.neoforge.fluids.FluidStack lastInput;

        void update(Tower tower, long now) {
            if (now == lastTick || tower.visualInput.isEmpty()) return;
            lastTick = now;
            // All four fluid snapshots are replaced together in the block entity update.
            if (lastInput != tower.visualInput) {
                lastInput = tower.visualInput;
                appearance.update(tower.visualInput, tower.condensate);
                if (appearance.current() == null) return;
                lower = tower.lower.isEmpty() ? appearance.current().condensate() : DistillationAppearance.Liquid.read(tower.lower);
                upper = tower.upper.isEmpty() ? appearance.current().condensate() : DistillationAppearance.Liquid.read(tower.upper);
            }
            int state = tower.visual;
            fx.tickPools(appearance.current(), state & 1, lower, (state >> 1 & 127) / 100F, upper, (state >> 8 & 127) / 100F);
        }
    }

    @Override public int getViewDistance() { return 112; }
    @Override public AABB getRenderBoundingBox(Tower tower) {
        return tower.layers == 0 ? new AABB(tower.getBlockPos()) : new AABB(tower.origin).expandTowards(6, tower.layers + 2, 6);
    }

    @Override public void render(Tower tower, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (tower.layers == 0) return;
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        float distance = (float) getRenderBoundingBox(tower).distanceToSqr(camera.getPosition());
        if (distance >= 96 * 96) return;
        Visual visual = cache.computeIfAbsent(tower, key -> new Visual());
        visual.update(tower, tower.getLevel().getGameTime());
        var offset = tower.origin.subtract(tower.getBlockPos());
        pose.pushPose();
        pose.translate(offset.getX(), offset.getY(), offset.getZ());
        visual.fx.draw(pose, buffers, tower.layers, DistillationEffects.Mode.BOTH, distance, camera.getYRot(), partial);
        pose.popPose();
    }
}
