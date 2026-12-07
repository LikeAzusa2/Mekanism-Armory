package dev.likeazusa2.mekanismarmory.client.quantum;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A CPU buffer for the entity renderer's already-posed geometry.
 *
 * <p>Every layer a renderer draws in an entity/block vertex format (texture, colour, overlay, light and normal)
 * is kept with its own {@link RenderType}, so the frozen fragments reproduce the original material, UV, light,
 * colour and normal of each skin, eyes, emissive or equipment surface. Outlines, name tags, leashes, glint and
 * other post effects use other vertex formats and are silently discarded so they can never end up inside the
 * cut mesh; a renderer that only draws such passes therefore captures nothing and its native model stays
 * visible. Quads are captured whole so their original {@code 0-2} diagonal survives clipping.</p>
 *
 * <p>Nothing in this class touches the client display list state: it is a plain {@link MultiBufferSource}
 * that the real renderer writes into, and the caller restores any modified entity field afterwards.</p>
 *
 * <p>A capture built for the vanilla EnderDragon additionally narrows the accepted layers to the real native
 * skin base (with its death DECAL remapped onto the skin layer) and the native eyes pass; see
 * {@link DragonMaterials}. The native death explosion, rays and crystal beam are not part of the corpse shell.</p>
 */
final class QuantumMeshCapture implements MultiBufferSource {
    private static final int VERTEX_LIMIT = 32_768;
    /** {@code OverlayTexture.v(true)}; hit flashes are stripped so the frozen mesh never stays red. */
    private static final int RED_OVERLAY_V = 3;
    /** {@code OverlayTexture.v(false)}. */
    private static final int WHITE_OVERLAY_V = 10;
    private static final ResourceLocation DRAGON_SKIN =
            ResourceLocation.withDefaultNamespace("textures/entity/enderdragon/dragon.png");
    private static final ResourceLocation DRAGON_EYES =
            ResourceLocation.withDefaultNamespace("textures/entity/enderdragon/dragon_eyes.png");
    private static DragonMaterials dragonMaterials;

    private final Map<RenderType, Consumer> layers = new LinkedHashMap<>();
    private final List<QuantumCutMesh.Face> faces = new ArrayList<>();
    private final VertexConsumer discard = new Consumer(null, 0);
    private final DragonMaterials dragon;
    private int vertexCount;
    private boolean invalid;

    QuantumMeshCapture() {
        this(null);
    }

    QuantumMeshCapture(DragonMaterials dragon) {
        this.dragon = dragon;
    }

    /**
     * The exact native EnderDragon materials, rebuilt through the vanilla factories.
     *
     * <p>Every entity render type is produced by a {@code Util.memoize}d factory, so
     * {@code RenderType.entityCutoutNoCull(dragon.png)}, {@code RenderType.entityDecal(dragon.png)} and
     * {@code RenderType.eyes(dragon_eyes.png)} return the very same instances {@code EnderDragonRenderer} keeps
     * in its private constants (pinned {@code RenderType.java} lines 98-110, 201-213, 254-272, 822-828, 870-872,
     * 886-888). Recognition is therefore reference identity on public API: no {@code toString()}, no texture
     * lookup and no reflection.</p>
     *
     * <p>{@code dragonExplosionAlpha}, both death rays and the crystal beam are deliberately absent: rays are
     * {@code POSITION}/{@code POSITION_COLOR} layers that the format filter already drops, and an unknown layer is
     * dropped by the whitelist as well. The eyes layer is kept as its own draw layer, exactly like the native
     * renderer's extra pass over the same model; its repeated contour adds no second cut cap because
     * {@code QuantumCutMesh} de-duplicates coincident contour geometry per layer.</p>
     */
    record DragonMaterials(RenderType skin, RenderType decal, RenderType eyes) {
        /** {@return the layer one captured native dragon face belongs to, or {@code null} to drop it} */
        RenderType layer(RenderType requested) {
            // The death DECAL is the same skin geometry drawn depth-equal on top of the vanishing explosion.
            if (requested == skin || requested == decal) return skin;
            return requested == eyes ? eyes : null;
        }
    }

    /** {@return the shared native dragon material set; only called on the client render thread} */
    static DragonMaterials dragonMaterials() {
        DragonMaterials current = dragonMaterials;
        if (current == null) {
            current = new DragonMaterials(RenderType.entityCutoutNoCull(DRAGON_SKIN),
                    RenderType.entityDecal(DRAGON_SKIN), RenderType.eyes(DRAGON_EYES));
            dragonMaterials = current;
        }
        return current;
    }

    @Override
    public VertexConsumer getBuffer(RenderType requested) {
        if (requested.format() != DefaultVertexFormat.NEW_ENTITY && requested.format() != DefaultVertexFormat.BLOCK) {
            return discard; // Outlines, names, leashes, glint and other effects are separate passes.
        }
        RenderType type = requested;
        if (dragon != null) {
            type = dragon.layer(requested);
            if (type == null) return discard;
        }
        int verticesPerFace = switch (type.mode()) {
            case QUADS -> 4;
            case TRIANGLES -> 3;
            default -> 0;
        };
        return verticesPerFace == 0 ? discard : layers.computeIfAbsent(type, key -> new Consumer(key, verticesPerFace));
    }

    /** {@return the captured faces, or an empty list if the capture was truncated or is malformed} */
    List<QuantumCutMesh.Face> finish() {
        if (invalid) return List.of();
        for (Consumer layer : layers.values()) {
            layer.finishVertex();
            if (invalid || !layer.face.isEmpty()) return List.of();
        }
        return faces;
    }

    private final class Consumer implements VertexConsumer {
        private final RenderType type;
        private final int verticesPerFace;
        private final List<QuantumCutMesh.Vertex> face;
        private boolean hasVertex;
        private float x, y, z, u, v, nx, ny, nz;
        private int color, overlay, light;

        Consumer(RenderType type, int verticesPerFace) {
            this.type = type;
            this.verticesPerFace = verticesPerFace;
            face = new ArrayList<>(verticesPerFace);
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            if (type == null || invalid) return this;
            finishVertex();
            if (++vertexCount > VERTEX_LIMIT || !Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                invalid = true;
                return this;
            }
            this.x = x;
            this.y = y;
            this.z = z;
            u = v = nx = ny = nz = 0;
            color = -1;
            overlay = QuantumCutMesh.NO_OVERLAY;
            light = 0;
            hasVertex = true;
            return this;
        }

        void finishVertex() {
            if (!hasVertex || invalid) return;
            hasVertex = false;
            face.add(new QuantumCutMesh.Vertex(new Vec3(x, y, z), color, u, v, overlay, light, new Vec3(nx, ny, nz)));
            if (face.size() == verticesPerFace) {
                faces.add(QuantumCutMesh.Face.source(type, List.copyOf(face)));
                face.clear();
            }
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            color = (alpha & 255) << 24 | (red & 255) << 16 | (green & 255) << 8 | blue & 255;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            this.u = u;
            this.v = v;
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            // A hit flash captured at death must not tint the frozen mesh for its whole lifetime.
            overlay = (u & 65535) | ((v == RED_OVERLAY_V ? WHITE_OVERLAY_V : v & 65535) << 16);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            light = (u & 65535) | (v & 65535) << 16;
            return this;
        }

        @Override
        public VertexConsumer setNormal(float x, float y, float z) {
            nx = x;
            ny = y;
            nz = z;
            return this;
        }
    }
}
