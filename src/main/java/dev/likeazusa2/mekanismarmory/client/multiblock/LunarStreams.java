package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleFunction;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/** Centerlines are built once in the south-facing array's coordinate system.
 * The vertex shader expands each pair toward the camera, keeping the trails readable edge-on. */
final class LunarStreams {
    private static ShaderInstance shader;
    static final RenderType TYPE = RenderType.create("armory_lunar_streams", DefaultVertexFormat.POSITION_TEX_COLOR,
          VertexFormat.Mode.QUADS, 32768, false, false, RenderType.CompositeState.builder()
                .setShaderState(new RenderStateShard.ShaderStateShard(() -> shader))
                .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                .setCullState(RenderStateShard.NO_CULL)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));

    private record Point(float x, float y, float z, int tx, int ty, int tz, float u, int style) {}
    private static final Point[] MAIN = bake(false);
    private static final Point[] DETAIL = bake(true);

    static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(), MekanismArmory.id("lunar_stream"),
              DefaultVertexFormat.POSITION_TEX_COLOR), loaded -> shader = loaded);
    }

    private static Point[] bake(boolean detail) {
        var paths = new ArrayList<Point>();
        for (int side : new int[]{-1, 1}) {
            // Inner edge of each upper constraint arm, tapering to a projected point in the open gap.
            if (!detail) {
                strip(paths, 28, 3, u -> {
                    double v = 1 - u;
                    double x = 10.42*v*v + 16.4*u*v + .30*u*u;
                    double y = .12 + 10.08*u - 2.68*u*u;
                    return new Vec3(side*x, y, -5+.20*u);
                });
                strip(paths, 36, 4, u -> {
                    double a = -1.32 + u*2.75;
                    return new Vec3(side*10.52*Math.cos(a), .12, 10.52*Math.sin(a));
                });
            }
            // The four diagonal emitters point along Z. The side pair points along X.
            connect(paths, side*11.54, 0, detail);
            connect(paths, side*7, -8.54, detail);
            connect(paths, side*7, 8.54, detail);
        }
        return paths.toArray(Point[]::new);
    }

    private static void connect(List<Point> points, double x, double z, boolean detail) {
        double a = Math.atan2(z,x), start = Math.hypot(x,z);
        strip(points, 16, detail ? 2 : 1, u -> {
            double r = start + (7.32-start)*u;
            double angle = a + u*u*(detail ? .60 : .45);
            double lift = Math.sin(u*Math.PI)*(detail ? -.34 : .48);
            return new Vec3(r*Math.cos(angle), lift, r*Math.sin(angle));
        });
    }

    private static void strip(List<Point> points, int steps, int style, DoubleFunction<Vec3> curve) {
        for (int i = 0; i <= steps; i++) {
            double u = i/(double) steps;
            Vec3 p = curve.apply(u);
            Vec3 tangent = curve.apply(u+.001).subtract(curve.apply(u-.001)).normalize().scale(127);
            Point vertex = new Point((float)p.x, (float)p.y, (float)p.z, (int)Math.round(tangent.x),
                  (int)Math.round(tangent.y), (int)Math.round(tangent.z), (float)u, style);
            if (i != 0) points.add(vertex);
            if (i != steps) points.add(vertex);
        }
    }

    static void draw(PoseStack poses, MultiBufferSource buffers, Vec3 local, float charge, double distanceSq) {
        if (shader == null || distanceSq >= 60*60) return;
        // Local translation starts at the controller's lower corner, not its center.
        int x = (int)Math.signum(.5 - local.x), z = (int)Math.signum(.5 - local.z);
        float distance = (float)Math.sqrt(distanceSq);
        emit(poses, buffers, MAIN, x, z, charge, Mth.clamp((60-distance)/14, 0, 1));
        if (distance < 36) emit(poses, buffers, DETAIL, x, z, charge, Mth.clamp((36-distance)/8, 0, 1));
    }

    private static void emit(PoseStack poses, MultiBufferSource buffers, Point[] path, int x, int z, float charge, float fade) {
        var pose = poses.last();
        var out = buffers.getBuffer(TYPE);
        int alpha = Math.round(255*fade);
        for (int i = 0; i < path.length; i++) {
            var p = path[i];
            float v = (i % 2 == 0 ? -1 : 1) * (p.style + charge*.5F);
            for (int edge = 0; edge < 2; edge++, v = -v) {
                out.addVertex(pose, z*p.x+x*p.z, p.y, z*p.z-x*p.x).setUv(p.u, v)
                      .setColor(128+z*p.tx+x*p.tz, 128+p.ty, 128+z*p.tz-x*p.tx, alpha);
            }
        }
    }

    private LunarStreams() {}
}
