package dev.likeazusa2.mekanismarmory.client.disintegration;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Face;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Vertex;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** A separate CPU sink: the quantum capture/splitting implementation is deliberately unchanged. */
public final class DisintegrationCapture implements MultiBufferSource {
    public static final int MAX_VERTICES = 32_768;
    private static final int MAX_PARTS = 192;
    private static final Map<ModelPart, String> NAMES = Collections.synchronizedMap(new WeakHashMap<>());
    private static DisintegrationCapture active;
    private final Map<RenderType, Consumer> layers = new LinkedHashMap<>();
    private final List<Face> faces = new ArrayList<>();
    private final List<Part> parts = new ArrayList<>();
    private final Deque<Integer> stack = new ArrayDeque<>();
    private final Map<ModelPart, Integer> unnamed = new IdentityHashMap<>();
    private final VertexConsumer discard = new Consumer(null, 0);
    private final boolean dragon;
    private int count;
    private boolean invalid;

    public record Part(String name, int parent, Vec3 pivot) {}
    public record Mesh(List<Face> faces, List<Part> parts, int vertices) {}

    public DisintegrationCapture(boolean dragon) { this.dragon = dragon; }

    public void begin() {
        if (active != null) throw new IllegalStateException("Nested dissolution capture");
        active = this;
    }
    public void end() { if (active == this) active = null; stack.clear(); }

    /** getChild is also called during native model construction; weak names carry no renderer/material ownership. */
    public static void name(ModelPart part, String name) { if (part != null) NAMES.put(part, name); }

    public static void enter(ModelPart part, Map<String, ModelPart> children, PoseStack pose) {
        DisintegrationCapture c = active;
        if (c == null) return;
        children.forEach((name, child) -> NAMES.put(child, name));
        String name = NAMES.get(part);
        if (name == null) name = "part_" + c.unnamed.computeIfAbsent(part, ignored -> c.unnamed.size());
        name = canonicalName(name);
        Vec3 pivot;
        pose.pushPose();
        try {
            part.translateAndRotate(pose);
            Vector3f p = pose.last().pose().transformPosition(new Vector3f());
            pivot = new Vec3(p.x, p.y, p.z);
        } finally { pose.popPose(); }
        int index = -1;
        for (int i = 0; i < c.parts.size(); i++) {
            Part existing = c.parts.get(i);
            if (existing.name.equals(name) && existing.pivot.distanceToSqr(pivot) < 1.0e-8) { index = i; break; }
        }
        if (index == -1 && c.parts.size() < MAX_PARTS) {
            index = c.parts.size();
            c.parts.add(new Part(name, c.stack.isEmpty() ? -1 : c.stack.peek(), pivot));
        }
        if (index == -1) c.invalid = true;
        c.stack.push(index);
    }

    public static void exit() { if (active != null && !active.stack.isEmpty()) active.stack.pop(); }

    private static String canonicalName(String name) {
        return switch (name) {
            case "hat" -> "head";
            case "jacket" -> "body";
            case "left_sleeve" -> "left_arm";
            case "right_sleeve" -> "right_arm";
            case "left_pants" -> "left_leg";
            case "right_pants" -> "right_leg";
            default -> name;
        };
    }

    @Override
    public VertexConsumer getBuffer(RenderType requested) {
        if (requested.format() != DefaultVertexFormat.NEW_ENTITY && requested.format() != DefaultVertexFormat.BLOCK) return discard;
        RenderType type = requested;
        if (dragon) {
            ResourceLocation skin = ResourceLocation.withDefaultNamespace("textures/entity/enderdragon/dragon.png");
            RenderType base = RenderType.entityCutoutNoCull(skin);
            if (type == RenderType.entityDecal(skin)) type = base;
            if (type != base && type != RenderType.eyes(
                    ResourceLocation.withDefaultNamespace("textures/entity/enderdragon/dragon_eyes.png"))) return discard;
        }
        int size = switch (type.mode()) { case QUADS -> 4; case TRIANGLES -> 3; default -> 0; };
        return size == 0 ? discard : layers.computeIfAbsent(type, key -> new Consumer(key, size));
    }

    public Mesh finish() {
        for (Consumer consumer : layers.values()) {
            consumer.finishVertex();
            if (!consumer.face.isEmpty()) invalid = true;
        }
        return invalid || faces.isEmpty() ? null : new Mesh(List.copyOf(faces), List.copyOf(parts), count);
    }

    private final class Consumer implements VertexConsumer {
        private final RenderType type;
        private final int size;
        private final List<Vertex> face = new ArrayList<>(4);
        private boolean pending;
        private int group, faceGroup, color, overlay, light;
        private float x, y, z, u, v, nx, ny, nz;

        Consumer(RenderType type, int size) { this.type = type; this.size = size; }
        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            if (type == null || invalid) return this;
            finishVertex();
            if (++count > MAX_VERTICES || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                invalid = true; return this;
            }
            this.x = x; this.y = y; this.z = z;
            group = stack.isEmpty() ? -1 : stack.peek();
            color = -1; overlay = 10 << 16; light = 0;
            u = v = nx = ny = nz = 0; pending = true;
            return this;
        }
        void finishVertex() {
            if (!pending || invalid) return;
            pending = false;
            if (!Float.isFinite(u) || !Float.isFinite(v) || !Float.isFinite(nx) || !Float.isFinite(ny) || !Float.isFinite(nz)) {
                invalid = true; return;
            }
            if (face.isEmpty()) faceGroup = group;
            else if (faceGroup != group) { invalid = true; return; }
            face.add(new Vertex(new Vec3(x, y, z), color, u, v, overlay, light, new Vec3(nx, ny, nz)));
            if (face.size() == size) {
                faces.add(new Face(type, faceGroup, List.copyOf(face)));
                face.clear();
            }
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            color = (a & 255) << 24 | (r & 255) << 16 | (g & 255) << 8 | b & 255; return this;
        }
        @Override public VertexConsumer setUv(float u, float v) { this.u = u; this.v = v; return this; }
        @Override public VertexConsumer setUv1(int u, int v) { overlay = (u & 65535) | (v == 3 ? 10 : v & 65535) << 16; return this; }
        @Override public VertexConsumer setUv2(int u, int v) { light = (u & 65535) | (v & 65535) << 16; return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { nx = x; ny = y; nz = z; return this; }
    }
}
