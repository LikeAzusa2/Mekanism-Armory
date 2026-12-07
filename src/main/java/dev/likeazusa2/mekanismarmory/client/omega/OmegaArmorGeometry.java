package dev.likeazusa2.mekanismarmory.client.omega;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Runtime geometry of the four approved Meka-Omega armor pieces.
 *
 * <p>The approved art is exported as static OBJ (blocks, front {@code -Z}, bilateral mirror about {@code x = 0}). This class
 * parses the runtime OBJ copies produced by {@code tools/convert_meka_omega.py} and groups the faces by bone so the renderer
 * can attach each group to the matching vanilla {@code HumanoidModel} part. It never reads or writes the read-only source art.
 *
 * <h2>Native coordinate space</h2>
 * The native {@code MekaSuitArmor} applies
 * {@code QuadTransformation.list(rotate(0, 0, 180), translate(-1, 0.5, 0))} to its baked quads. Mekanism's
 * {@code RotationTransformation} rotates around the model centre {@code (0.5, 0.5, 0.5)}, so the net mapping is
 * {@code (x, y, z) -> (-x, 1.5 - y, z)} and the per-bone arm/leg translations are applied afterwards. The same net transform
 * is reproduced here with a plain JOML matrix, which keeps the Omega pieces on the native MekaSuit joint pivots instead of
 * one block off in X/Y.
 *
 * <h2>UVs</h2>
 * Blockbench exports OBJ with the V axis flipped (OBJ V0 is the bottom of the texture, Minecraft's is the top). The native
 * NeoForge OBJ loader is invoked with {@code flipV = true} and restores the top-down convention; this hand-written reader
 * therefore flips V itself. The converter keeps the exported OBJ untouched and documents the same convention.
 */
public final class OmegaArmorGeometry {

    /** The four armor pieces, keyed by the runtime OBJ base name. */
    public enum Piece {
        HELMET("helmet", EnumSet.of(Bone.HEAD)),
        BODYARMOR("bodyarmor", EnumSet.of(Bone.BODY, Bone.RIGHT_ARM, Bone.LEFT_ARM, Bone.CORE_OUTER_RING,
              Bone.CORE_INNER_RING)),
        LEGGINGS("leggings", EnumSet.of(Bone.BODY, Bone.RIGHT_LEG, Bone.LEFT_LEG)),
        BOOTS("boots", EnumSet.of(Bone.RIGHT_LEG, Bone.LEFT_LEG));

        private final String id;
        private final Set<Bone> requiredBones;

        Piece(String id, Set<Bone> requiredBones) {
            this.id = id;
            this.requiredBones = requiredBones;
        }

        public String id() {
            return id;
        }

        /** {@return the bones this piece must contain for a complete runtime mesh}. */
        public Set<Bone> requiredBones() {
            return requiredBones;
        }

        /** {@return the runtime OBJ resource location under the omega armor namespace}. */
        public ResourceLocation objLocation() {
            return MekanismArmory.id("models/armor/omega/meka_omega_" + id + ".obj");
        }

        /** {@return the standalone runtime diffuse texture of this piece}. */
        public ResourceLocation texture() {
            return MekanismArmory.id("textures/models/armor/omega/meka_omega_" + id + ".png");
        }

        /** {@return the standalone runtime emissive texture of this piece}. */
        public ResourceLocation emissive() {
            return MekanismArmory.id("textures/models/armor/omega/meka_omega_" + id + "_emissive.png");
        }
    }

    /** The bone a face belongs to, resolved from the OBJ object/group name. */
    public enum Bone {
        HEAD, BODY, RIGHT_ARM, LEFT_ARM, RIGHT_LEG, LEFT_LEG, CORE_OUTER_RING, CORE_INNER_RING;

        /**
         * Resolves a Blockbench object/group name such as {@code meka_omega_bodyarmor_left_arm} or
         * {@code meka_omega_helmet} to its bone.
         *
         * <p>The specific names are tested before the generic ones, and the helmet export is named
         * {@code meka_omega_helmet} (it does not contain {@code head}), so {@code helmet} is an explicit case.
         */
        static Bone fromGroup(String group) {
            String name = group.toLowerCase(Locale.ROOT);
            if (name.contains("core_outer_ring")) {
                return CORE_OUTER_RING;
            } else if (name.contains("core_inner_ring")) {
                return CORE_INNER_RING;
            } else if (name.contains("right_arm")) {
                return RIGHT_ARM;
            } else if (name.contains("left_arm")) {
                return LEFT_ARM;
            } else if (name.contains("right_leg")) {
                return RIGHT_LEG;
            } else if (name.contains("left_leg")) {
                return LEFT_LEG;
            } else if (name.contains("helmet")) {
                return HEAD;
            } else if (name.contains("head")) {
                return HEAD;
            } else if (name.endsWith("_body") || name.equals("body")) {
                return BODY;
            }
            return null;
        }
    }

    /** One triangle-ready quad: four vertices with pre-transformed position, normal and normalized UV. */
    public static final class Quad {
        final Vector3f[] pos = new Vector3f[4];
        final Vector3f[] normal = new Vector3f[4];
        final float[] u = new float[4];
        final float[] v = new float[4];

        Quad() {
            for (int i = 0; i < 4; i++) {
                pos[i] = new Vector3f();
                normal[i] = new Vector3f();
            }
        }
    }

    /** Parsed geometry of a single piece: quads per bone plus the transformed ring spin centres. */
    public static final class Mesh {
        private final Map<Bone, List<Quad>> quads = new EnumMap<>(Bone.class);
        private final Map<Bone, Vector3f> ringCenters = new EnumMap<>(Bone.class);

        public List<Quad> quads(Bone bone) {
            return quads.getOrDefault(bone, List.of());
        }

        public Vector3f ringCenter(Bone bone) {
            return ringCenters.get(bone);
        }

        public boolean isEmpty() {
            return quads.isEmpty();
        }

        /** {@return the total number of emitted triangles (each stored quad is one triangle)}. */
        public int triangleCount() {
            int total = 0;
            for (List<Quad> list : quads.values()) {
                total += list.size();
            }
            return total;
        }

        /** {@return the bones that actually carry geometry}. */
        public Set<Bone> bones() {
            Set<Bone> bones = EnumSet.noneOf(Bone.class);
            for (Map.Entry<Bone, List<Quad>> entry : quads.entrySet()) {
                if (!entry.getValue().isEmpty()) {
                    bones.add(entry.getKey());
                }
            }
            return bones;
        }

        /**
         * Checks that this mesh carries every bone the slot needs and that every stored value is finite.
         *
         * @param piece the piece this mesh belongs to
         *
         * @return {@code null} when the mesh is complete, otherwise a human-readable problem description
         */
        public String validate(Piece piece) {
            if (isEmpty()) {
                return "no faces were grouped into any bone";
            }
            for (Bone bone : piece.requiredBones()) {
                if (quads(bone).isEmpty()) {
                    return "missing required bone group " + bone.name().toLowerCase(Locale.ROOT);
                }
            }
            for (Map.Entry<Bone, List<Quad>> entry : quads.entrySet()) {
                for (Quad quad : entry.getValue()) {
                    for (int i = 0; i < 4; i++) {
                        Vector3f p = quad.pos[i];
                        if (!Float.isFinite(p.x) || !Float.isFinite(p.y) || !Float.isFinite(p.z)
                              || !Float.isFinite(quad.u[i]) || !Float.isFinite(quad.v[i])) {
                            return "non-finite vertex data on bone " + entry.getKey().name().toLowerCase(Locale.ROOT);
                        }
                    }
                }
            }
            if ((piece == Piece.BODYARMOR)
                  && (ringCenters.get(Bone.CORE_OUTER_RING) == null || ringCenters.get(Bone.CORE_INNER_RING) == null)) {
                return "missing core ring spin centre";
            }
            return null;
        }
    }

    //Native MekaSuit base transform: 180 degrees about the model centre (0.5, 0.5, 0.5) then translate (-1, 0.5, 0).
    //Net of that sequence is (x, y, z) -> (-x, 1.5 - y, z).
    private static final Matrix4f BASE_TRANSFORM = new Matrix4f()
          .translate(-0.5F, 1.0F, 0.5F)
          .rotateZ((float) Math.PI)
          .translate(-0.5F, -0.5F, -0.5F);
    private static final Matrix3f BASE_NORMAL = new Matrix3f().rotateZ((float) Math.PI);

    //Per-bone offsets applied after BASE_TRANSFORM, matching the native MekaSuit ModelPos arm/leg translations.
    private static final Map<Bone, Vector3f> BONE_OFFSETS = new EnumMap<>(Bone.class);

    static {
        BONE_OFFSETS.put(Bone.RIGHT_ARM, new Vector3f(0.3125F, -0.125F, 0.0F));
        BONE_OFFSETS.put(Bone.LEFT_ARM, new Vector3f(-0.3125F, -0.125F, 0.0F));
        BONE_OFFSETS.put(Bone.RIGHT_LEG, new Vector3f(0.125F, -0.75F, 0.0F));
        BONE_OFFSETS.put(Bone.LEFT_LEG, new Vector3f(-0.125F, -0.75F, 0.0F));
    }

    //Ring spin centres in art space (blocks), from the approved README anchors (art units / 16).
    private static final Map<Bone, Vector3f> RING_CENTERS_ART = new EnumMap<>(Bone.class);

    static {
        RING_CENTERS_ART.put(Bone.CORE_OUTER_RING, new Vector3f(0.0F, 19.3F / 16.0F, -3.52F / 16.0F));
        RING_CENTERS_ART.put(Bone.CORE_INNER_RING, new Vector3f(0.0F, 19.3F / 16.0F, -3.59F / 16.0F));
    }

    private static final Map<Piece, Mesh> MESHES = new EnumMap<>(Piece.class);
    private static boolean loaded;

    private OmegaArmorGeometry() {
    }

    /** {@return the parsed mesh of a piece, or {@code null} when its runtime OBJ is absent or not yet loaded}. */
    public static Mesh mesh(Piece piece) {
        return MESHES.get(piece);
    }

    /** {@return whether every piece mesh is loaded and passes validation}. */
    public static boolean complete() {
        for (Piece piece : Piece.values()) {
            Mesh mesh = MESHES.get(piece);
            if (mesh == null || mesh.validate(piece) != null) {
                return false;
            }
        }
        return true;
    }

    /** {@return whether a resource reload already applied geometry (used by the one-time validation log)}. */
    public static boolean loaded() {
        return loaded;
    }

    /** {@return a compact, human-readable summary of the loaded geometry for logs and reports}. */
    public static String describe() {
        StringBuilder builder = new StringBuilder("Omega armor geometry:");
        for (Piece piece : Piece.values()) {
            Mesh mesh = MESHES.get(piece);
            builder.append(' ').append(piece.id()).append('=');
            if (mesh == null) {
                builder.append("missing");
            } else {
                String problem = mesh.validate(piece);
                builder.append(mesh.triangleCount()).append(" tri");
                if (problem != null) {
                    builder.append(" (").append(problem).append(')');
                }
            }
        }
        return builder.toString();
    }

    /** Native resource reload listener that re-parses all four runtime OBJ files. */
    public static SimplePreparableReloadListener<Map<Piece, Mesh>> reloadListener() {
        return new SimplePreparableReloadListener<>() {
            @Override
            protected Map<Piece, Mesh> prepare(ResourceManager manager, ProfilerFiller profiler) {
                Map<Piece, Mesh> parsed = new EnumMap<>(Piece.class);
                for (Piece piece : Piece.values()) {
                    try {
                        parsed.put(piece, parsePiece(manager, piece));
                    } catch (IOException | RuntimeException exception) {
                        //A missing/broken runtime OBJ is reported and skipped; the renderer degrades to no Omega geometry
                        //rather than crashing the client. The converter is the authoritative producer of these files.
                        mekanism.common.Mekanism.logger.error("Cannot load Omega armor geometry {}", piece.objLocation(), exception);
                    }
                }
                return parsed;
            }

            @Override
            protected void apply(Map<Piece, Mesh> prepared, ResourceManager manager, ProfilerFiller profiler) {
                MESHES.clear();
                MESHES.putAll(prepared);
                loaded = true;
                for (Piece piece : Piece.values()) {
                    Mesh mesh = prepared.get(piece);
                    if (mesh == null) {
                        mekanism.common.Mekanism.logger.warn("Omega armor piece {} has no runtime geometry", piece.id());
                        continue;
                    }
                    String problem = mesh.validate(piece);
                    if (problem != null) {
                        mekanism.common.Mekanism.logger.warn("Omega armor piece {} is incomplete: {}", piece.id(), problem);
                    }
                }
                mekanism.common.Mekanism.logger.info(describe());
            }
        };
    }

    private static Mesh parsePiece(ResourceManager manager, Piece piece) throws IOException {
        Resource resource = manager.getResourceOrThrow(piece.objLocation());
        List<Vector3f> vertices = new ArrayList<>();
        List<Vector3f> normals = new ArrayList<>();
        List<float[]> uvs = new ArrayList<>();
        Mesh mesh = new Mesh();
        Bone current = null;
        try (Reader reader = resource.openAsReader(); BufferedReader buffered = new BufferedReader(reader)) {
            String line;
            while ((line = buffered.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\\s+");
                switch (parts[0]) {
                    case "o", "g" -> current = parts.length > 1 ? Bone.fromGroup(parts[1]) : null;
                    case "v" -> vertices.add(new Vector3f(f(parts[1]), f(parts[2]), f(parts[3])));
                    case "vn" -> normals.add(new Vector3f(f(parts[1]), f(parts[2]), f(parts[3])));
                    case "vt" -> uvs.add(new float[]{f(parts[1]), parts.length > 2 ? f(parts[2]) : 0.0F});
                    case "f" -> addFace(mesh, current, parts, vertices, normals, uvs);
                    default -> {
                        // mtllib/usemtl/s and other directives are not needed for runtime rendering.
                    }
                }
            }
        }
        // Pre-compute the transformed ring spin centres.
        for (Map.Entry<Bone, Vector3f> entry : RING_CENTERS_ART.entrySet()) {
            Vector3f center = new Vector3f(entry.getValue());
            center.mulPosition(BASE_TRANSFORM);
            mesh.ringCenters.put(entry.getKey(), center);
        }
        return mesh;
    }

    private static void addFace(Mesh mesh, Bone bone, String[] parts, List<Vector3f> vertices, List<Vector3f> normals,
          List<float[]> uvs) {
        if (bone == null) {
            //Faces outside a recognised bone group cannot be attached to a vanilla part; skip them.
            return;
        }
        int count = parts.length - 1;
        if (count < 3) {
            return;
        }
        //Fan-triangulate the polygon (quads and n-gons) into triangles, each emitted as a quad with a duplicated corner.
        for (int i = 1; i + 1 < count; i++) {
            Quad quad = new Quad();
            boolean ok = fillVertex(quad, 0, parts[1], vertices, normals, uvs)
                  && fillVertex(quad, 1, parts[1 + i], vertices, normals, uvs)
                  && fillVertex(quad, 2, parts[1 + i + 1], vertices, normals, uvs);
            if (!ok) {
                continue;
            }
            //The approved OBJ always carries vn; compute a fallback normal per triangle when it does not.
            if (quad.normal[0].lengthSquared() < 1.0E-8F) {
                Vector3f fallback = new Vector3f(quad.pos[1]).sub(quad.pos[0])
                      .cross(new Vector3f(quad.pos[2]).sub(quad.pos[0]));
                if (fallback.lengthSquared() > 1.0E-8F) {
                    fallback.normalize();
                    for (int k = 0; k < 3; k++) {
                        quad.normal[k].set(fallback);
                    }
                }
            }
            //Duplicate the last corner to keep a valid quad for the QUADS render type.
            quad.pos[3].set(quad.pos[2]);
            quad.normal[3].set(quad.normal[2]);
            quad.u[3] = quad.u[2];
            quad.v[3] = quad.v[2];
            Vector3f offset = BONE_OFFSETS.get(bone);
            if (offset != null) {
                for (int k = 0; k < 4; k++) {
                    quad.pos[k].add(offset);
                }
            }
            mesh.quads.computeIfAbsent(bone, key -> new ArrayList<>()).add(quad);
        }
    }

    private static boolean fillVertex(Quad quad, int index, String token, List<Vector3f> vertices, List<Vector3f> normals,
          List<float[]> uvs) {
        String[] chunks = token.split("/");
        int vi = Integer.parseInt(chunks[0]) - 1;
        if (vi < 0 || vi >= vertices.size()) {
            return false;
        }
        Vector3f position = new Vector3f(vertices.get(vi));
        position.mulPosition(BASE_TRANSFORM);
        quad.pos[index].set(position);
        if (chunks.length > 2 && !chunks[2].isEmpty()) {
            int ni = Integer.parseInt(chunks[2]) - 1;
            if (ni >= 0 && ni < normals.size()) {
                Vector3f normal = new Vector3f(normals.get(ni));
                normal.mul(BASE_NORMAL).normalize();
                quad.normal[index].set(normal);
            }
        }
        if (chunks.length > 1 && !chunks[1].isEmpty()) {
            int ti = Integer.parseInt(chunks[1]) - 1;
            if (ti >= 0 && ti < uvs.size()) {
                //Blockbench writes OBJ V flipped (bottom-up); Minecraft's V is top-down.
                quad.u[index] = uvs.get(ti)[0];
                quad.v[index] = 1.0F - uvs.get(ti)[1];
            }
        }
        return true;
    }

    private static float f(String value) {
        return Float.parseFloat(value);
    }

    /**
     * Emits the quads of one bone with the current {@link PoseStack} pose already positioned at that bone.
     *
     * @param consumer  target vertex consumer (already bound to the desired render type/texture)
     * @param pose      current pose (bone transform already applied by the caller)
     * @param quads     quads to emit
     * @param light     packed light
     * @param overlay   overlay light
     * @param r         red tint 0..1
     * @param g         green tint 0..1
     * @param b         blue tint 0..1
     * @param a         alpha 0..1
     */
    public static void emit(VertexConsumer consumer, PoseStack.Pose pose, List<Quad> quads, int light, int overlay,
          float r, float g, float b, float a) {
        for (Quad quad : quads) {
            for (int i = 0; i < 4; i++) {
                Vector3f p = quad.pos[i];
                Vector3f n = quad.normal[i];
                consumer.addVertex(pose, p.x, p.y, p.z)
                      .setColor(r, g, b, a)
                      .setUv(quad.u[i], quad.v[i])
                      .setOverlay(overlay)
                      .setLight(light)
                      .setNormal(pose, n.x, n.y, n.z);
            }
        }
    }

    /** {@return the vanilla arm bone corresponding to a side, for arm rendering}. */
    public static Bone armBone(HumanoidArm side) {
        return side == HumanoidArm.RIGHT ? Bone.RIGHT_ARM : Bone.LEFT_ARM;
    }
}
