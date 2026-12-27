package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockTile;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import java.io.IOException;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/** Narrow opaque inlays. The terrain mesh remains the distant and disabled fallback. */
final class LiquidGlassRenderer implements BlockEntityRenderer<ArmoryMultiblockTile> {
    private static ShaderInstance shader;
    static final RenderType TYPE = RenderType.create("armory_liquid_glass", DefaultVertexFormat.POSITION_TEX_COLOR,
          VertexFormat.Mode.QUADS, 65536, false, false, RenderType.CompositeState.builder()
                .setShaderState(new RenderStateShard.ShaderStateShard(() -> shader))
                .setLayeringState(RenderStateShard.POLYGON_OFFSET_LAYERING)
                .setTransparencyState(RenderStateShard.NO_TRANSPARENCY)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                .createCompositeState(false));
    static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(), MekanismArmory.id("liquid_glass"),
              DefaultVertexFormat.POSITION_TEX_COLOR), loaded -> shader = loaded);
    }

    private record Vertex(float x, float y, float z, float u, float v, int phase) {}
    private record Face(Direction normal, int mask, Vertex[] vertices) {}
    private static final Face[][] SHAPES = new Face[64][];
    static {
        for (int bits = 0; bits < 64; bits++) {
            var faces = new ArrayList<Face>();
            for (Direction normal : Direction.values()) {
                if ((bits & 1 << normal.ordinal()) != 0) continue;
                var up = ArmoryConnectedModel.faceUp(normal);
                var right = ArmoryConnectedModel.faceRight(normal);
                int mask = 0;
                Direction[] edges = {up, right, up.getOpposite(), right.getOpposite()};
                for (int i = 0; i < 4; i++) if ((bits & 1 << edges[i].ordinal()) != 0) mask |= 1 << i;
                float l = (mask & 8) != 0 ? -.5F : -.1F, r = (mask & 2) != 0 ? .5F : .1F;
                float t = (mask & 1) != 0 ? .5F : .1F, b = (mask & 4) != 0 ? -.5F : -.1F;
                faces.add(new Face(normal, mask, new Vertex[]{vertex(normal, right, up, l, b),
                      vertex(normal, right, up, r, b), vertex(normal, right, up, r, t), vertex(normal, right, up, l, t)}));
            }
            SHAPES[bits] = faces.toArray(Face[]::new);
        }
    }
    private static Vertex vertex(Direction n, Direction right, Direction up, float u, float v) {
        float x = .5F * (1 + n.getStepX()) + u * right.getStepX() + v * up.getStepX();
        float y = .5F * (1 + n.getStepY()) + u * right.getStepY() + v * up.getStepY();
        float z = .5F * (1 + n.getStepZ()) + u * right.getStepZ() + v * up.getStepZ();
        return new Vertex(x,y,z,u,v,Math.round((x+y-z+1)*32));
    }

    @Override public int getViewDistance() { return 48; }
    @Override public void render(ArmoryMultiblockTile tile, float partial, PoseStack stack, MultiBufferSource buffers,
          int light, int overlay) {
        if (shader == null || !ArmoryAudio.LIQUID_GLASS.get()) return;
        var pos = tile.getBlockPos();
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double x = camera.x - pos.getX(), y = camera.y - pos.getY(), z = camera.z - pos.getZ();
        int phase = ((pos.getX() + pos.getY() - pos.getZ()) & 3) * 32;
        int kind = switch (ArmoryMegastructures.part(tile.getBlockState()).role) {
            case SUPPORT -> 0;
            case COLLECTION -> 1;
            default -> 2;
        };
        var pose = stack.last();
        var out = buffers.getBuffer(TYPE);
        for (var face : SHAPES[tile.segmentLinks()]) {
            Direction n = face.normal;
            if ((x-.5)*n.getStepX() + (y-.5)*n.getStepY() + (z-.5)*n.getStepZ() <= .5) continue;
            for (var p : face.vertices) {
                out.addVertex(pose, p.x, p.y, p.z).setUv(p.u, p.v).setColor(face.mask, kind, phase + p.phase, 255);
            }
        }
    }
}
