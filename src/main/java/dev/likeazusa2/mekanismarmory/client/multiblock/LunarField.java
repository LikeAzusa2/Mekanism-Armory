package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.io.IOException;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/** One convex envelope per controller. Inward winding submits only the exit surface,
 * including when the viewer is inside. The shader resolves the visible layers and their depth. */
final class LunarField {
    static ShaderInstance shader;
    static final RenderType FIELD = RenderType.create("armory_lunar_field", DefaultVertexFormat.POSITION_TEX_COLOR,
          VertexFormat.Mode.QUADS, 8192, false, false, RenderType.CompositeState.builder()
                .setShaderState(new RenderStateShard.ShaderStateShard(() -> shader))
                .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));

    private static final int SIDES = 12;
    private static final int[] HULL = envelope();

    static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(), MekanismArmory.id("lunar_field"),
              DefaultVertexFormat.POSITION_TEX_COLOR), loaded -> {
                  LunarGravity.release();
                  shader = loaded;
              });
    }

    // Eighth-block integer positions are exactly representable in both the mesh and the RGB channels.
    private static int[] envelope() {
        int[] radii = {0, 40, 88, 88, 40, 0};
        int[] heights = {-56, -56, -9, 9, 56, 56};
        int[] mesh = new int[(radii.length - 1) * SIDES * 4 * 3];
        int index = 0;
        for (int band = 0; band < radii.length - 1; band++) {
            for (int side = 0; side < SIDES; side++) {
                for (int corner = 0; corner < 4; corner++) {
                    double angle = (side + (corner == 1 || corner == 2 ? 1 : 0)) * (2 * Math.PI / SIDES);
                    int row = band + (corner >= 2 ? 1 : 0);
                    mesh[index++] = (int) Math.round(radii[row] * Math.cos(angle));
                    mesh[index++] = heights[row];
                    mesh[index++] = (int) Math.round(radii[row] * Math.sin(angle));
                }
            }
        }
        return mesh;
    }

    static void draw(PoseStack poses, MultiBufferSource buffers, double time, float charge, float approach) {
        if (shader == null) return;
        var pose = poses.last();
        int phase = Math.round(255 * approach);
        var out = buffers.getBuffer(FIELD);
        float cycle = (float) ((time % 240) * (2 * Math.PI / 240));
        for (int i = 0; i < HULL.length; i += 3) {
            int x = HULL[i], y = HULL[i + 1], z = HULL[i + 2];
            out.addVertex(pose, x * .125F, y * .125F, z * .125F).setUv(charge, cycle)
                  .setColor(x + 128, y + 128, z + 128, phase);
        }
    }

    private LunarField() {}
}
