package dev.likeazusa2.mekanismarmory.client.machine;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMachine;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryTile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.client.model.data.ModelData;

/** Draws both standalone Blockbench moving parts at rest as well as while working. */
public final class ArmoryIndustryRenderer<TILE extends ArmoryIndustryTile> implements BlockEntityRenderer<TILE> {
    public ArmoryIndustryRenderer(BlockEntityRendererProvider.Context context) {
    }

    public static ModelResourceLocation part(String machine, String part) {
        return ModelResourceLocation.standalone(MekanismArmory.id("block/" + machine + "_" + part));
    }

    @Override
    public void render(TILE tile, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        String name = tile.machine() == ArmoryIndustryMachine.PRECISION ? "precision_processor" : "ammunition_assembler";
        boolean working = tile.status() == ArmoryIndustryTile.Status.WORKING;
        // Server progress freezes on blockage; active interpolation advances only during real work.
        double cycle = ((tile.progress() + (working ? partialTick : 0)) % 20) / 20.0;
        double press = working || tile.progress() > 0 ? (1 - Math.cos(cycle * Math.PI * 2)) * 0.5 : 0;
        pose.pushPose();
        pose.translate(0.5, 0.5, 0.5);
        Direction facing = tile.getDirection();
        // These moving parts sit in the open front, outside the opaque machine's light sample.
        int openingLight = LevelRenderer.getLightColor(tile.getLevel(), tile.getBlockPos().relative(facing));
        int partLight = LightTexture.pack(Math.max(LightTexture.block(light), LightTexture.block(openingLight)),
              Math.max(LightTexture.sky(light), LightTexture.sky(openingLight)));
        float angle = switch (facing) {
            case EAST -> -90;
            case SOUTH -> 180;
            case WEST -> 90;
            default -> 0;
        };
        pose.mulPose(Axis.YP.rotationDegrees(angle));
        pose.translate(-0.5, -0.5, -0.5);
        renderPart(tile, name, "tool", 0, -press / 16.0, 0, pose, buffers, partLight, overlay);
        double travel = Math.sin(cycle * Math.PI * 2) * (working || tile.progress() > 0 ? 1 / 16.0 : 0);
        boolean precision = tile.machine() == ArmoryIndustryMachine.PRECISION;
        // The mill crosses the workpiece; the assembler feeds cases along the press bed.
        renderPart(tile, name, "clamp", precision ? travel * 0.4 : 0, 0, precision ? 0 : travel * 0.6,
              pose, buffers, partLight, overlay);
        pose.popPose();
    }

    private void renderPart(TILE tile, String machine, String part, double x, double y, double z, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        BakedModel model = Minecraft.getInstance().getModelManager().getModel(part(machine, part));
        pose.pushPose();
        pose.translate(x, y, z);
        Minecraft.getInstance().getBlockRenderer().getModelRenderer().renderModel(pose.last(), buffers.getBuffer(RenderType.cutout()),
              tile.getBlockState(), model, 1, 1, 1, light, overlay, ModelData.EMPTY, RenderType.cutout());
        pose.popPose();
    }
}
