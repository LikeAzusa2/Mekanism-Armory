package dev.likeazusa2.mekanismarmory.client.horizon;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.multiblock.IndustrialFieldMaterial;
import dev.likeazusa2.mekanismarmory.common.horizon.HorizonBlocks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/** The unique station has no ticking block entities. Keep only its two local attachment points. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class StationProjection {
    private static BlockPos terminal, beacon;
    private static long nextSearch;
    private static final int CYAN = 0xC937FCEB;

    private StationProjection() {}

    private static void locate(ClientLevel level) {
        long tick = level.getGameTime();
        if (terminal != null && !HorizonBlocks.isTerminal(level.getBlockState(terminal))) terminal = null;
        if (beacon != null && !HorizonBlocks.isBeacon(level.getBlockState(beacon))) beacon = null;
        if ((terminal != null && beacon != null) || (tick < nextSearch && tick + 40 >= nextSearch)) return;
        nextSearch = tick + 40;
        var p = new BlockPos.MutableBlockPos();
        for (int y = 49; y < level.getMaxBuildHeight() - 8; y++) {
            if (terminal == null && HorizonBlocks.isTerminal(level.getBlockState(p.set(5, y, 11)))) terminal = p.immutable();
            if (beacon == null && HorizonBlocks.isBeacon(level.getBlockState(p.set(11, y, 6)))) beacon = p.immutable();
            if (terminal != null && beacon != null) break;
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        var mc = Minecraft.getInstance();
        var level = mc.level;
        if (level == null || !HorizonSky.ID.equals(level.dimension().location())) return;
        var eye = event.getCamera().getPosition();
        if (Math.abs(eye.x - 8) > 56 || Math.abs(eye.z - 8) > 56 || !level.hasChunkAt(BlockPos.ZERO)) return;
        locate(level);
        boolean desk = terminal != null && terminal.distToCenterSqr(eye) < 24 * 24;
        boolean pad = beacon != null && beacon.distToCenterSqr(eye) < 48 * 48;
        if (!desk && !pad) return;
        var buffers = mc.renderBuffers().bufferSource();
        var out = buffers.getBuffer(IndustrialFieldMaterial.packets());
        var pose = event.getPoseStack();
        float phase = (level.getGameTime() % 240 + event.getPartialTick().getGameTimeDeltaPartialTick(false)) * Mth.TWO_PI / 240;
        pose.pushPose();
        pose.translate(-eye.x, -eye.y, -eye.z);
        if (desk) {
            pose.pushPose();
            pose.translate(terminal.getX() + .5, terminal.getY() + 1.27 + .03 * Mth.sin(phase * 3), terminal.getZ() + .5);
            pose.mulPose(Axis.YP.rotation(phase));
            pose.mulPose(Axis.XP.rotation(.45f));
            ring(out, pose.last().pose(), .315f, .035f, CYAN, 8);
            ring(out, pose.last().pose(), .263f, .012f, 0x864BB6FF, 0);
            for (int i = 0; i < 4; i++) {
                pose.mulPose(Axis.XP.rotation(Mth.PI / 4));
                ring(out, pose.last().pose(), .138f, .014f, 0x8658DFFF, 0);
            }
            pose.popPose();
        }
        if (pad) {
            pose.translate(beacon.getX() + .5, beacon.getY() + .325, beacon.getZ() + .5);
            pose.mulPose(Axis.YP.rotation(phase));
            var mat = pose.last().pose();
            ring(out, mat, .43f, .024f, CYAN, 8);
            ring(out, mat, .34f, .017f, 0x9C4BE5FF, 0);
            ring(out, mat, .89f, .039f, 0x7551DDEE, 4);
            shaft(out, mat, .3f, 3.3f, 0x1953F2FF);
            shaft(out, mat, .06f, 4.5f, 0x403AEDFF);
        }
        pose.popPose();
        buffers.endBatch(IndustrialFieldMaterial.packets());
    }

    private static void ring(VertexConsumer out, Matrix4f mat, float r, float width, int tint, int gap) {
        for (int i = 0; i < 32; i++) {
            if (gap != 0 && i % gap == 0) continue;
            float a = i * Mth.TWO_PI / 32, b = (i + 1) * Mth.TWO_PI / 32;
            vertex(out, mat, a, r, 0, tint);
            vertex(out, mat, b, r, 0, tint);
            vertex(out, mat, b, r - width, 0, tint);
            vertex(out, mat, a, r - width, 0, tint);
        }
    }

    private static void shaft(VertexConsumer out, Matrix4f mat, float r, float height, int tint) {
        for (int i = 0; i < 12; i++) {
            float a = i * Mth.TWO_PI / 12, b = (i + 1) * Mth.TWO_PI / 12;
            vertex(out, mat, a, r, 0, tint);
            vertex(out, mat, b, r, 0, tint);
            vertex(out, mat, b, r, height, tint & 0xFFFFFF);
            vertex(out, mat, a, r, height, tint & 0xFFFFFF);
        }
    }

    private static void vertex(VertexConsumer out, Matrix4f mat, float a, float r, float y, int color) {
        out.addVertex(mat, r * Mth.sin(a), y, r * Mth.cos(a)).setColor(color);
    }
}
