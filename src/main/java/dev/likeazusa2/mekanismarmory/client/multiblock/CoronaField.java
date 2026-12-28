package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockData;
import dev.likeazusa2.mekanismarmory.common.multiblock.CoronaGenerator;
import dev.likeazusa2.mekanismarmory.common.multiblock.CoronaTracks;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** The controller submits one instance. All frames share the same strips and analytic stellar envelope. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class CoronaField {
    // Only the analytic photosphere writes depth. Transparent rays and the outer glow must not
    // occlude glass or weather in the empty corners of the enclosing mesh.
    static final RenderType SURFACE = layer("armory_photosphere", true);
    static final RenderType TYPE = layer("armory_corona", false);

    private static RenderType layer(String name, boolean solid) {
        return RenderType.create(name, DefaultVertexFormat.POSITION_TEX_COLOR,
              VertexFormat.Mode.QUADS, solid ? 4096 : 65_536, false, false, RenderType.CompositeState.builder()
                    .setShaderState(new RenderStateShard.ShaderStateShard(IndustrialFieldMaterial::coronaShader))
                    .setTextureState(new RenderStateShard.TextureStateShard(
                          MekanismArmory.id("textures/effect/corona_plasma.png"), true, false))
                    .setTransparencyState(solid ? RenderStateShard.NO_TRANSPARENCY : RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST).setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(solid ? RenderStateShard.COLOR_DEPTH_WRITE : RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));
    }

    private record Field(Vec3 center, double distanceSq, boolean rotated, boolean reverseBridge, float level, float ignition) {}
    // Style and detail are bytes. The other color channels carry per-instance load and ignition progress.
    private record Vertex(float x, float y, float z, float u, float v, int style, int detail) {}
    private static final List<Field> PENDING = new ArrayList<>();
    private static final Comparator<Field> FAR_FIRST = Comparator.comparingDouble(Field::distanceSq).reversed();
    private static final Vertex[] TRACKS = tracks();
    private static final Vertex[] BEAMS = beams();
    private static final Vertex[] ORBITS = orbits(80);
    private static final Vertex[] DISTANT_ORBITS = orbits(32);
    private static final Vertex[] STAR = star(19);
    private static final Vertex[] HALO = star(22);
    private static final Vertex[] PROMINENCES = prominences(14);
    private static final Vertex[] DISTANT_PROMINENCES = prominences(7);
    private static float fogStart, fogEnd;

    private CoronaField() {}

    private static Vertex[] tracks() {
        List<Vertex> vertices = new ArrayList<>();
        for (int h = -10; h <= 10; h++) {
            for (int x = -10; x <= 10; x++) {
                int mask = CoronaTracks.ringMask(x, h);
                if (mask == 0) continue;
                // Each stepped half-ring is 40 blocks long. Bit 6 reverses local U on westbound runs.
                int phase = h <= 0 ? 10 + h + Math.abs(x) : 30 + h - Math.abs(x);
                if ((x < 0) != (h > 0)) phase |= 64;
                // The diagonal bridges cover the inner track faces at the four corners.
                panel(vertices, x, h, -3, Direction.NORTH, mask, phase);
                panel(vertices, x, h, 3, Direction.SOUTH, mask, phase);
                if (Math.min(Math.abs(x), Math.abs(h)) < 6 || Math.max(Math.abs(x), Math.abs(h)) > 7) {
                    panel(vertices, x, h, -3, Direction.SOUTH, mask, phase);
                    panel(vertices, x, h, 3, Direction.NORTH, mask, phase);
                }
            }
        }
        bridges(vertices);
        return vertices.toArray(Vertex[]::new);
    }

    // Bake a single narrow strip along each uninterrupted exposed face of a bridge. The local
    // depth coordinate runs between the two rings even after the whole generator is rotated.
    private static void bridges(List<Vertex> vertices) {
        Direction[] sides = {Direction.WEST, Direction.EAST, Direction.UP, Direction.DOWN};
        for (int x = -9; x <= 9; ++x) {
            for (int h = -9; h <= 9; ++h) {
                int y = h + CoronaGenerator.CENTER_Y;
                // A one-block pole support has no longitudinal CTM connection or painted stripe.
                if (CoronaGenerator.role(x, y, 1) != StructurePart.ENERGY_BRIDGE) continue;
                for (Direction face : sides) {
                    int dx = face.getStepX(), dy = face.getStepY();
                    int start = -3;
                    for (int z = -2; z <= 3; ++z) {
                        var adjacent = CoronaGenerator.role(x + dx, y + dy, z);
                        if (CoronaGenerator.role(x, y, z) == StructurePart.ENERGY_BRIDGE
                              && (adjacent == null || adjacent == StructurePart.GLASS)) {
                            if (start == -3) start = z;
                        } else if (start != -3) {
                            // End tiles reserve six of their sixteen pixels for the metal cap.
                            float first = start - .5F + (start == -2 ? .375F : 0);
                            float last = z - .5F - (z == 3 ? .375F : 0);
                            for (int i = 0; i < 4; ++i) {
                                float depth = i < 2 ? first : last;
                                float across = (i == 0 || i == 3) ? -.125F : .125F;
                                vertices.add(new Vertex(x + dx * .503F + dy * across, h + dy * .503F + dx * across,
                                      depth, depth, across, 23, 0));
                            }
                            start = -3;
                        }
                    }
                }
            }
        }
    }

    private static void panel(List<Vertex> vertices, int x, int y, int z, Direction face, int style, int detail) {
        for (int i = 0; i < 4; i++) {
            float u = i == 0 || i == 3 ? -.5F : .5F;
            float v = i < 2 ? -.5F : .5F;
            float dx = face.getAxis() == Direction.Axis.X ? 0 : u;
            float dy = face.getAxis() == Direction.Axis.Y ? 0 : v;
            float dz = face.getAxis() == Direction.Axis.X ? u : face.getAxis() == Direction.Axis.Y ? v : 0;
            vertices.add(new Vertex(x + dx + face.getStepX() * .503F, y + dy + face.getStepY() * .503F,
                  z + dz + face.getStepZ() * .503F, u, v, style, detail));
        }
    }

    private static Vertex[] beams() {
        List<Vertex> vertices = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            double angle = index * Math.PI / 4;
            int arm = (index & 1) == 0 ? 7 : 5;
            int x = (int) Math.round(Math.sin(angle) * Math.sqrt(2)), y = (int) Math.round(-Math.cos(angle) * Math.sqrt(2));
            for (Direction side : Direction.values()) {
                if (x * side.getStepX() + y * side.getStepY() <= 0) panel(vertices, x * arm, y * arm, 0, side, 16, index);
            }
            // Adjacent edge faces meet at the actual emission point of a diagonal pole.
            for (int i = 0; i < 4; i++) {
                int u = i == 0 || i == 3 ? 0 : 1;
                vertices.add(new Vertex(x * (arm - .5F) * u, y * (arm - .5F) * u, 0, u, i < 2 ? -1 : 1, 17, index));
            }
        }
        return vertices.toArray(Vertex[]::new);
    }

    private static Vertex[] orbits(int segments) {
        List<Vertex> vertices = new ArrayList<>(segments * 8);
        for (int ring = 0; ring < 2; ring++) {
            for (int i = 0; i < segments; i++) {
                for (int corner = 0; corner < 4; corner++) {
                    float u = (i + (corner == 0 || corner == 3 ? 0 : 1)) / (float) segments;
                    float v = corner < 2 ? -1 : 1;
                    double a = u * 2 * Math.PI;
                    // Keep both orbits just outside the 4.8875-block photosphere.
                    double radius = (ring == 0 ? 5.066 : 5.2955) + .098 * v;
                    vertices.add(new Vertex((float) (radius * Math.cos(a)), (float) (radius * Math.sin(a)),
                          (float) ((ring == 0 ? .17 : -.23) * Math.sin(a)), u, v, 18, ring));
                }
            }
        }
        return vertices.toArray(Vertex[]::new);
    }

    // UV.x follows a field line, UV.y spans the ribbon. The vertex shader places both
    // the ribbon and its flare from the same magnetic pole and ignition radius.
    private static Vertex[] prominences(int segments) {
        int loops = 7;
        List<Vertex> vertices = new ArrayList<>(loops * (segments + 1) * 4);
        for (int loop = 0; loop < loops; loop++) {
            for (int i = 0; i <= segments; i++) {
                boolean flare = i == segments;
                for (int corner = 0; corner < 4; corner++) {
                    float u = corner == 0 || corner == 3 ? 0 : 1;
                    float v = corner < 2 ? -1 : 1;
                    vertices.add(new Vertex(0, 0, 0, flare ? 2 * u - 1 : (i + u) / segments, v, flare ? 21 : 20, loop));
                }
            }
        }
        return vertices.toArray(Vertex[]::new);
    }

    private static Vertex[] star(int style) {
        List<Vertex> vertices = new ArrayList<>(24);
        // A convex, outward-wound hull. The fragment shader evaluates only the exit faces, so it also
        // works when the camera is inside. The three low bits identify each corner in world axes.
        for (Direction side : Direction.values()) {
            Vec3 n = Vec3.atLowerCornerOf(side.getNormal());
            Vec3 u = side.getAxis() == Direction.Axis.X ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
            Vec3 v = n.cross(u);
            for (int i = 0; i < 4; i++) {
                Vec3 p = n.add(u.scale(i == 0 || i == 3 ? -1 : 1)).add(v.scale(i < 2 ? -1 : 1));
                int corner = (p.x > 0 ? 1 : 0) + (p.y > 0 ? 2 : 0) + (p.z > 0 ? 4 : 0);
                vertices.add(new Vertex((float) p.x * 4, (float) p.y * 4, (float) p.z * 4, 0, 0, style, corner));
            }
        }
        return vertices.toArray(Vertex[]::new);
    }

    static void submit(ArmoryMultiblockData data, BlockPos controller, float intensity, float ignition) {
        if (IndustrialFieldMaterial.coronaShader() == null) return;
        var min = data.getMinPos();
        var max = data.getMaxPos();
        Vec3 center = new Vec3((min.getX() + max.getX() + 1) * .5, min.getY() + CoronaGenerator.CENTER_Y + .5,
              (min.getZ() + max.getZ() + 1) * .5);
        // A shader pack can visit the same controller again in a shadow pass.
        for (int i = 0; i < PENDING.size(); i++) if (PENDING.get(i).center.equals(center)) return;
        fogStart = RenderSystem.getShaderFogStart();
        fogEnd = RenderSystem.getShaderFogEnd();
        Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        // The mesh's +Z is world +Z or, after a quarter turn, world -X. Start every bridge
        // on the controller ring even when the same bounds are built from the opposite end.
        boolean reverseBridge = data.rotated ? controller.getX() < center.x : controller.getZ() > center.z;
        PENDING.add(new Field(center, center.distanceToSqr(camera), data.rotated, reverseBridge, intensity, ignition));
    }

    @SubscribeEvent
    public static void begin(RenderFrameEvent.Pre event) {
        PENDING.clear();
    }

    // Iris replaces the intermediate buffers. Its world composite must finish before custom shading.
    static final boolean LATE_COMPOSITE = net.neoforged.fml.ModList.get().isLoaded("iris");
    private static final RenderLevelStageEvent.Stage STAGE = LATE_COMPOSITE
          ? RenderLevelStageEvent.Stage.AFTER_LEVEL : RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES;

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != STAGE || PENDING.isEmpty()) return;
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        var stack = RenderSystem.getModelViewStack();
        var oldProjection = RenderSystem.getProjectionMatrix();
        var sorting = RenderSystem.getVertexSorting();
        var shader = RenderSystem.getShader();
        int previousTexture = RenderSystem.getShaderTexture(0);
        float oldStart = RenderSystem.getShaderFogStart(), oldEnd = RenderSystem.getShaderFogEnd();
        stack.pushMatrix();
        try {
            // In vanilla draw before translucent glass. Under Iris use the final world depth.
            stack.set(event.getModelViewMatrix());
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(event.getProjectionMatrix(), sorting);
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            if (PENDING.size() > 1) PENDING.sort(FAR_FIRST);
            if (!LATE_COMPOSITE) {
                VertexConsumer surface = null;
                for (var field : PENDING) {
                    if (field.ignition <= .45F) continue;
                    if (surface == null) surface = buffers.getBuffer(SURFACE);
                    draw(surface, field.center.subtract(event.getCamera().getPosition()), field, STAR, 1);
                }
                if (surface != null) buffers.endBatch(SURFACE);
            }
            var out = buffers.getBuffer(TYPE);
            for (var field : PENDING) {
                Vec3 offset = field.center.subtract(event.getCamera().getPosition());
                float near = Mth.clamp((68 - (float) Math.sqrt(field.distanceSq)) / 14, 0, 1);
                if (near > 0) {
                    draw(out, offset, field, TRACKS, near);
                    draw(out, offset, field, BEAMS, near);
                }
                if (field.ignition > .45F) {
                    draw(out, offset, field, field.distanceSq < 42 * 42 ? ORBITS : DISTANT_ORBITS, 1);
                    // Iris has already composited world translucency. Its final framebuffer may not
                    // retain our depth writes, so cover the beams in draw order with the solid disk.
                    if (LATE_COMPOSITE) draw(out, offset, field, STAR, 1);
                    draw(out, offset, field, HALO, 1);
                    if (field.distanceSq < 54 * 54 && field.ignition > .6F) {
                        draw(out, offset, field, field.distanceSq < 28 * 28 ? PROMINENCES : DISTANT_PROMINENCES, 1);
                    }
                }
            }
            buffers.endBatch(TYPE);
        } finally {
            PENDING.clear();
            stack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(oldProjection, sorting);
            RenderSystem.setShaderTexture(0, previousTexture);
            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderFogStart(oldStart);
            RenderSystem.setShaderFogEnd(oldEnd);
        }
    }

    private static void draw(VertexConsumer out, Vec3 offset, Field field, Vertex[] mesh, float fade) {
        int power = Math.round(255 * field.level * fade);
        int ignition = Math.round(255 * field.ignition);
        // The two UV floats on the sphere hull are unused by its analytic mapping. Keep
        // sub-tick precision here instead of visibly quantizing radius to an eight-bit channel.
        boolean sphere = mesh == STAR || mesh == HALO;
        boolean rotate = field.rotated && !sphere;
        for (Vertex vertex : mesh) {
            float x = rotate ? -vertex.z : vertex.x;
            float z = rotate ? vertex.x : vertex.z;
            float u = vertex.style == 23 && field.reverseBridge ? -vertex.u : vertex.u;
            out.addVertex((float) offset.x + x, (float) offset.y + vertex.y, (float) offset.z + z)
                  .setUv(sphere ? field.ignition : u, sphere ? field.level : vertex.v).setColor(vertex.style, power, ignition,
                        vertex.detail | (rotate && (vertex.style == 17 || vertex.style == 20 || vertex.style == 21) ? 128 : 0));
        }
    }
}
