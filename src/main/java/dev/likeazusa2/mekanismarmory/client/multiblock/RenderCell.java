package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Cell;
import java.util.WeakHashMap;
import mekanism.api.recipes.ElectrolysisRecipe.ElectrolysisRecipeOutput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.fluids.FluidStack;

final class RenderCell implements BlockEntityRenderer<Cell> {
    private static final ResourceLocation BUBBLE = MekanismArmory.id("block/electrolysis/bubble");
    private static final ResourceLocation FLECK = MekanismArmory.id("block/electrolysis/fleck");
    private static final ResourceLocation RIPPLE = MekanismArmory.id("block/electrolysis/ripple");
    private final WeakHashMap<Cell, Visual> cache = new WeakHashMap<>();

    private static final class Visual {
        final ElectrolysisAppearance appearance = new ElectrolysisAppearance();
        FluidStack source;

        ElectrolysisAppearance.Profile read(Cell cell) {
            if (source != cell.visualInput) {
                source = cell.visualInput;
                if (cell.left.isEmpty() || cell.right.isEmpty()) appearance.update(source, null);
                else appearance.updateProducts(source, new ElectrolysisRecipeOutput(cell.left, cell.right));
            }
            return appearance.current();
        }
    }

    private static Direction facing(Cell cell) {
        return cell.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING);
    }

    @Override public int getViewDistance() { return 112; }
    @Override public AABB getRenderBoundingBox(Cell cell) {
        if (cell.length == 0) return new AABB(cell.getBlockPos());
        boolean x = facing(cell).getAxis() == Direction.Axis.X;
        return new AABB(cell.origin).expandTowards(x ? cell.length - 1 : 6, 4, x ? 6 : cell.length - 1);
    }

    @Override public void render(Cell cell, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (cell.length == 0 || (cell.visual & 127) == 0 || cell.visualInput.isEmpty()) return;
        var mc = Minecraft.getInstance();
        var camera = mc.gameRenderer.getMainCamera();
        double distance = getRenderBoundingBox(cell).distanceToSqr(camera.getPosition());
        if (distance >= 96 * 96) return;
        var profile = cache.computeIfAbsent(cell, key -> new Visual()).read(cell);
        if (profile == null) return;
        var atlas = mc.getTextureAtlas(TextureAtlas.LOCATION_BLOCKS);
        var fluid = atlas.apply(profile.still());
        var side = facing(cell);
        int length = cell.length;
        float rotation = switch (side) { case EAST -> -90; case WEST -> 90; case SOUTH -> 180; default -> 0; };
        boolean x = side.getAxis() == Direction.Axis.X;
        pose.pushPose();
        var offset = cell.origin.subtract(cell.getBlockPos());
        pose.translate(offset.getX() + (x ? length : 7) * .5, offset.getY(), offset.getZ() + (x ? 7 : length) * .5);
        pose.mulPose(Axis.YP.rotationDegrees(rotation));
        pose.translate(-3.5, 0, -length * .5);
        var m = pose.last().pose();
        VertexConsumer out = buffers.getBuffer(DistillationEffects.TYPE);
        float y = 1.005F + 2.96F * (cell.visual & 127) / 100;
        int tint = profile.argb();
        int color = (tint & 0xFFFFFF) | (int) ((tint >>> 24) * .57F) << 24;
        float end = length - 1.01F;
        // A few broad sheets instead of per-block liquid meshes. Stay inside the glazing.
        for (float start = 1.01F; start < end; start += 4) {
            float stop = Math.min(end, start + 4);
            DistillationEffects.surface(m, out, fluid, 1.01F, start, 5.99F, stop, y, color);
            for (float edge = 1.01F; edge < 6; edge += 4.98F)
                DistillationEffects.quad(m, out, fluid, edge, 1.002F, start, edge, y, stop, color);
        }
        float time = (cell.getLevel().getGameTime() % 24000) + partial;
        if ((cell.visual >>> 8) != 0 && distance < 24 * 24) {
            float a = (cell.visual >> 8 & 7) + .5F;
            float b = (cell.visual >>> 11) + .5F;
            float radius = .12F + .34F * (time % 16) / 16;
            DistillationEffects.surface(m, out, atlas.apply(RIPPLE), a-radius, b-radius, a+radius, b+radius, y+.016F, 0xAEFFFFFF);
        }
        if ((cell.visual & 128) != 0 && distance < 48 * 48 && y > 1.08F) {
            float yaw = (camera.getYRot() + rotation) * Mth.DEG_TO_RAD;
            float dx = Mth.cos(yaw), dz = Mth.sin(yaw);
            boolean near = distance < 24 * 24;
            for (int i = 0; i < 2; i++) {
                var product = i == 0 ? profile.left() : profile.right();
                var sprite = atlas.apply(product.deposit() ? FLECK : BUBBLE);
                float share = (float) (i == 0 ? profile.leftShare() : profile.rightShare());
                int count = near ? 2 + Math.round(5 * share) : 2;
                float center = 2.5F + 2 * i;
                for (int z = 1; z < length - 1; z += near ? 1 : 2) {
                    for (int j = 0; j < count; j++) {
                        float phase = (time / (24 + (j % 3) * 8) + z * .371F + j * .623F + i * .49F) % 1;
                        float r = Math.min(.086F, (y - 1.01F) * .23F) * (.65F + phase * .35F);
                        float h = 1.01F + r + (y - 1.01F - 2 * r) * phase;
                        float a = center + .4F * Mth.sin(z * 13 + j * 39 + phase * 2);
                        float b = z + ((j & 1) == 0 ? .18F : .82F);
                        if (product.deposit()) h = 1.01F + r + (y - 1.01F - 2 * r) * ((z + j * 3) % 7) / 7;
                        DistillationEffects.quad(m, out, sprite, a - dx*r, h-r, b-dz*r, a+dx*r, h+r, b+dz*r,
                              product.rgb() | 0xDA000000);
                    }
                    if (near && !product.deposit()) {
                        float r = .09F + .18F * ((time / 32 + z * .61F) % 1);
                        DistillationEffects.surface(m, out, atlas.apply(RIPPLE), center-r, z+.19F-r, center+r, z+.19F+r,
                              y+.009F, product.rgb() | 0x88000000);
                    }
                }
            }
        }
        pose.popPose();
    }
}
