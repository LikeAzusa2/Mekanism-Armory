package dev.likeazusa2.mekanismarmory.client.disintegration;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationCapture.Mesh;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationCapture.Part;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Face;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Patch;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Sample;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Vertex;
import dev.likeazusa2.mekanismarmory.common.network.DisintegrationPayload;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Standalone deterministic checks against the pinned Minecraft/NeoForge classes, also run by Gradle check. */
public final class DisintegrationDeterministicTest {
    private static int assertions;
    private static final UUID UUID_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final ResourceLocation WORLD = ResourceLocation.withDefaultNamespace("overworld");

    public static void main(String[] args) throws ReflectiveOperationException {
        codecs();
        protocol();
        surfaces();
        articulation();
        terrain();
        dragon();
        generic();
        tombstones();
        resourceReloadLifecycle();
        nativeMixinDescriptors();
        anatomies();
        System.out.println("PASS disintegration: 11 deterministic suites, " + assertions + " assertions");
    }

    private static DisintegrationPayload prepare() {
        return new DisintegrationPayload(DisintegrationPayload.Stage.PREPARE, WORLD, 37, UUID_A, 901,
                123456, 87654, new Vec3(-13.5, 72.25, 91.125), new Vec3(0.6, 0, 0.8));
    }

    private static void codecs() {
        for (DisintegrationPayload.Stage stage : DisintegrationPayload.Stage.values()) {
            DisintegrationPayload packet = prepare().withStage(stage);
            FriendlyByteBuf b = new FriendlyByteBuf(Unpooled.buffer());
            try {
                DisintegrationPayload.STREAM_CODEC.encode(b, packet);
                check(packet.equals(DisintegrationPayload.STREAM_CODEC.decode(b)), "Codec must preserve entire identity");
                check(b.readableBytes() == 0, "Codec must consume exactly one packet");
            } finally { b.release(); }
        }
        rejects(() -> new DisintegrationPayload(DisintegrationPayload.Stage.PREPARE, WORLD, -1, UUID_A, 1, 1, 1, Vec3.ZERO, new Vec3(0, 1, 0)));
        rejects(() -> new DisintegrationPayload(DisintegrationPayload.Stage.PREPARE, WORLD, 1, UUID_A, 0, 1, 1, Vec3.ZERO, new Vec3(0, 1, 0)));
        rejects(() -> new DisintegrationPayload(DisintegrationPayload.Stage.PREPARE, WORLD, 1, UUID_A, 1, -1, 1, Vec3.ZERO, new Vec3(0, 1, 0)));
        rejects(() -> new DisintegrationPayload(DisintegrationPayload.Stage.PREPARE, WORLD, 1, UUID_A, 1, 1, 1, new Vec3(Double.NaN, 0, 0), new Vec3(0, 1, 0)));
        rejects(() -> new DisintegrationPayload(DisintegrationPayload.Stage.PREPARE, WORLD, 1, UUID_A, 1, 1, 1, Vec3.ZERO, Vec3.ZERO));
        rejects(() -> new DisintegrationPayload(DisintegrationPayload.Stage.PREPARE, WORLD, 1, UUID_A, 1, 1, 1, Vec3.ZERO, new Vec3(2, 0, 0)));
        FriendlyByteBuf malformed = new FriendlyByteBuf(Unpooled.buffer());
        try { malformed.writeVarInt(3); rejects(() -> DisintegrationPayload.STREAM_CODEC.decode(malformed)); }
        finally { malformed.release(); }
    }

    private static void protocol() {
        Object world = new Object(), source = new Object();
        DisintegrationPayload p = prepare(), commit = p.withStage(DisintegrationPayload.Stage.COMMIT);
        DisintegrationTransaction tx = new DisintegrationTransaction(world, source, p);
        check(!tx.hides(world, source, UUID_A, 37), "PREPARE cannot hide");
        tx.captured(true);
        check(!tx.hides(world, source, UUID_A, 37), "Successful PREPARE capture still cannot hide");
        check(!tx.apply(new Object(), source, commit), "Reject another world instance");
        check(!tx.apply(world, new Object(), commit), "Reject another entity instance");
        List<DisintegrationPayload> mismatches = List.of(
                new DisintegrationPayload(commit.stage(), ResourceLocation.withDefaultNamespace("the_end"), 37, UUID_A, 901, 123456, 87654, p.origin(), p.direction()),
                new DisintegrationPayload(commit.stage(), WORLD, 38, UUID_A, 901, 123456, 87654, p.origin(), p.direction()),
                new DisintegrationPayload(commit.stage(), WORLD, 37, new UUID(0, 2), 901, 123456, 87654, p.origin(), p.direction()),
                new DisintegrationPayload(commit.stage(), WORLD, 37, UUID_A, 902, 123456, 87654, p.origin(), p.direction()),
                new DisintegrationPayload(commit.stage(), WORLD, 37, UUID_A, 901, 123457, 87654, p.origin(), p.direction()),
                new DisintegrationPayload(commit.stage(), WORLD, 37, UUID_A, 901, 123456, 87655, p.origin(), p.direction()),
                new DisintegrationPayload(commit.stage(), WORLD, 37, UUID_A, 901, 123456, 87654, p.origin().add(1, 0, 0), p.direction()),
                new DisintegrationPayload(commit.stage(), WORLD, 37, UUID_A, 901, 123456, 87654, p.origin(), new Vec3(0, 1, 0)));
        for (DisintegrationPayload wrong : mismatches) check(!tx.apply(world, source, wrong), "Reject changed immutable tuple");
        check(tx.apply(world, source, commit), "Matching COMMIT succeeds");
        check(tx.hides(world, source, UUID_A, 37), "Committed captured source hides");
        check(!tx.hides(world, new Object(), UUID_A, 37), "Reused entity id never inherits hide");
        check(!tx.hides(new Object(), source, UUID_A, 37), "New client world never inherits hide");
        check(!tx.hides(world, source, new UUID(0, 2), 37), "Changed UUID never inherits hide");
        check(!tx.apply(world, source, commit), "Duplicate COMMIT is idempotent");
        check(!tx.apply(world, source, p.withStage(DisintegrationPayload.Stage.CANCEL)), "CANCEL cannot undo committed death");
        DisintegrationTransaction failed = new DisintegrationTransaction(world, source, p);
        failed.captured(false); failed.apply(world, source, commit);
        check(!failed.hides(world, source, UUID_A, 37), "Capture failure plus COMMIT retains native model");
        DisintegrationTransaction cancelled = new DisintegrationTransaction(world, source, p);
        cancelled.captured(true);
        check(cancelled.apply(world, source, p.withStage(DisintegrationPayload.Stage.CANCEL)), "Cancel prepared capture");
        check(!cancelled.apply(world, source, commit), "Commit after cancel cannot resurrect effect");
        check(!cancelled.hides(world, source, UUID_A, 37), "Cancelled capture never hides");
    }

    private static Vertex vertex(double x, double y, double z) {
        return new Vertex(new Vec3(x, y, z), 0xff99bbdd, (float)x, (float)z, 10 << 16, 0x00f000b0, new Vec3(0, 1, 0));
    }
    private static void surfaces() {
        Face square = new Face(null, 0, List.of(vertex(0, 0, 0), vertex(2, 0, 0), vertex(2, 0, 2), vertex(0, 0, 2)));
        List<Patch> patches = DisintegrationGeometry.patches(List.of(square), 41);
        check(patches.size() > 8 && patches.size() <= DisintegrationGeometry.MAX_PATCHES, "Bounded real surface subdivision");
        close(area(patches, 0), 4, 1.0e-7, "Full original area at tick 20");
        double previous = 4;
        for (int tick = 20; tick <= 70; tick++) {
            double area = area(patches, DisintegrationGeometry.threshold(tick));
            check(area <= previous + 1.0e-8, "Surface disappears monotonically");
            previous = area;
        }
        close(previous, 0, 0, "No surviving skin surface at tick 70");
        double mid = area(patches, DisintegrationGeometry.threshold(45));
        check(mid > 0.2 && mid < 3.8, "Intermediate phase contains actual holes");
        double edgeArea = 0;
        for (Patch patch : patches) {
            List<Sample> band = DisintegrationGeometry.clip(patch.vertices(), 0.5, true);
            edgeArea += polygonArea(DisintegrationGeometry.clip(band, 0.545, false));
            for (Sample sample : patch.vertices()) {
                Vertex v = sample.vertex();
                close(v.u(), v.position().x, 1.0e-6, "Tessellation retains U");
                close(v.v(), v.position().z, 1.0e-6, "Tessellation retains V");
                check(v.color() >>> 24 == 255 && v.light() == 0x00f000b0 && v.overlay() == 10 << 16, "Material alpha/light/overlay retained");
                close(sample.field(), DisintegrationGeometry.field(v.position(), 41), 0, "Coincident surface fields agree");
            }
        }
        check(edgeArea > 0 && edgeArea < mid, "Warm edge is a narrow surface band");
        check(patches.equals(DisintegrationGeometry.patches(List.of(square), 41)), "Geometry seed is deterministic");
        check(!patches.equals(DisintegrationGeometry.patches(List.of(square), 42)), "Different seed changes holes");
        Face zero = new Face(null, 0, List.of(vertex(0, 0, 0), vertex(0, 0, 0), vertex(0, 0, 0)));
        check(DisintegrationGeometry.patches(List.of(zero), 41).isEmpty(), "Degenerate triangles produce no fake material");
    }
    private static double area(List<Patch> patches, double threshold) {
        return patches.stream().mapToDouble(p -> polygonArea(DisintegrationGeometry.clip(p.vertices(), threshold, true))).sum();
    }
    private static double polygonArea(List<Sample> polygon) {
        double area = 0;
        for (int i = 1; i + 1 < polygon.size(); i++) area += polygon.get(i).vertex().position().subtract(polygon.getFirst().vertex().position())
                .cross(polygon.get(i + 1).vertex().position().subtract(polygon.getFirst().vertex().position())).length() / 2;
        return area;
    }

    private static Mesh humanoid() {
        List<Part> parts = List.of(new Part("body", -1, new Vec3(0, 1.3, 0)),
                new Part("head", -1, new Vec3(0, 1.6, 0)),
                new Part("left_arm", -1, new Vec3(-0.32, 1.55, 0)),
                new Part("right_arm", -1, new Vec3(0.32, 1.55, 0)),
                new Part("left_leg", -1, new Vec3(-0.16, 0.85, 0)),
                new Part("right_leg", -1, new Vec3(0.16, 0.85, 0)));
        List<Face> faces = new ArrayList<>();
        box(faces, 0, new Vec3(0, 1.22, 0), new Vec3(0.26, 0.4, 0.14));
        box(faces, 1, new Vec3(0, 1.84, 0), new Vec3(0.23, 0.23, 0.23));
        box(faces, 2, new Vec3(-0.4, 1.2, 0), new Vec3(0.13, 0.34, 0.13));
        box(faces, 3, new Vec3(0.4, 1.2, 0), new Vec3(0.13, 0.34, 0.13));
        box(faces, 4, new Vec3(-0.16, 0.48, 0), new Vec3(0.13, 0.36, 0.13));
        box(faces, 5, new Vec3(0.16, 0.48, 0), new Vec3(0.13, 0.36, 0.13));
        return new Mesh(faces, parts, faces.size() * 4);
    }
    private static void articulation() {
        Mesh mesh = humanoid();
        Vec3 origin = new Vec3(9, 2, 7);
        DisintegrationRig a = new DisintegrationRig(mesh, origin, new Vec3(0, 0, 1), 81, false);
        DisintegrationRig b = new DisintegrationRig(mesh, origin, new Vec3(0, 0, 1), 81, false);
        check(!a.degraded() && a.bodies().size() == 6 && a.joints().size() == 5, "Six independently moving native body groups");
        for (Face face : mesh.faces()) for (Vertex v : face.vertices()) {
            close(a.body(a.bodyFor(face.part())).transform(v.position(), 0).distanceTo(origin.add(v.position())), 0, 1.0e-6, "Initial posed geometry remains exact");
        }
        for (int tick = 0; tick < 80; tick++) {
            a.tick(DisintegrationRig.EMPTY); b.tick(DisintegrationRig.EMPTY);
            check(a.maxJointError() < 0.045, "Articulation keeps joint anchors constrained");
            for (int i = 0; i < a.bodies().size(); i++) {
                check(a.body(i).position(1).equals(b.body(i).position(1)), "Fixed-step position determinism");
                check(a.body(i).rotation(1).equals(b.body(i).rotation(1)), "Fixed-step quaternion determinism");
                check(Double.isFinite(a.body(i).position(1).lengthSqr()), "No nonfinite simulation");
            }
        }
        check(a.body(0).position(1).y > origin.y + a.body(0).center().y, "Gravity is cancelled and drift rises");
        check(a.body(0).rotation(1).conjugate().mul(a.body(2).rotation(1)).angle() > 0.15, "Limbs really rotate relative to torso");
        Vec3 stopped = a.body(0).position(1); a.tick(DisintegrationRig.EMPTY);
        check(stopped.equals(a.body(0).position(1)), "Physics work ends at bounded 80 ticks");
    }
    private static void terrain() {
        DisintegrationRig rig = new DisintegrationRig(humanoid(), Vec3.ZERO, new Vec3(0, -1, 0), 91, false);
        DisintegrationRig.Terrain floor = new DisintegrationRig.Terrain() {
            public Vec3 move(AABB box, Vec3 delta) {
                return new Vec3(delta.x, Math.max(delta.y, Math.min(0, -box.minY)), delta.z);
            }
            public boolean free(AABB box) { return box.minY >= -1.0e-7; }
        };
        for (int tick = 0; tick < 80; tick++) {
            rig.tick(floor);
            for (DisintegrationRig.Body body : rig.bodies()) check(body.bounds().minY >= -1.0e-6, "Terrain contact prevents penetration");
            check(rig.maxJointError() < 0.08, "Terrain contacts retain constrained limbs");
        }
    }
    private static void dragon() {
        List<Part> parts = new ArrayList<>(); List<Face> faces = new ArrayList<>();
        dragonPart(parts, faces, "body", -1, new Vec3(0, 3, 0));
        for (int i = 0; i < 5; i++) dragonPart(parts, faces, "neck", -1, new Vec3(0, 3, -0.6 * (i + 1)));
        dragonPart(parts, faces, "head", -1, new Vec3(0, 3, -3.6));
        dragonPart(parts, faces, "jaw", 6, new Vec3(0, 2.8, -3.7));
        dragonPart(parts, faces, "left_wing", -1, new Vec3(-0.6, 3, 0));
        dragonPart(parts, faces, "left_wing_tip", 8, new Vec3(-1.5, 3, 0));
        dragonPart(parts, faces, "right_wing", -1, new Vec3(0.6, 3, 0));
        dragonPart(parts, faces, "right_wing_tip", 10, new Vec3(1.5, 3, 0));
        for (int i = 0; i < 4; i++) {
            int parent = parts.size();
            Vec3 p = new Vec3(i % 2 == 0 ? -0.5 : 0.5, 2.7, i < 2 ? -0.5 : 0.5);
            dragonPart(parts, faces, (i % 2 == 0 ? "left" : "right") + (i < 2 ? "_front_leg" : "_hind_leg"), -1, p);
            dragonPart(parts, faces, "foot_" + i, parent, p.add(0, -0.5, 0));
        }
        for (int i = 0; i < 12; i++) dragonPart(parts, faces, "neck", -1, new Vec3(0, 3, 0.6 * (i + 1)));
        DisintegrationRig rig = new DisintegrationRig(new Mesh(faces, parts, faces.size() * 4), Vec3.ZERO,
                new Vec3(0, 1, 0), 123, true);
        check(!rig.degraded(), "Dedicated dragon rig is articulated");
        check(rig.bodies().stream().filter(b -> b.name().startsWith("neck_")).count() == 5, "Five independent dragon neck segments");
        check(rig.bodies().stream().filter(b -> b.name().startsWith("tail_")).count() == 12, "Twelve independent dragon tail segments");
        check(rig.joints().stream().anyMatch(j -> rig.body(j.child()).name().equals("head")
                && rig.body(j.parent()).name().equals("neck_4")), "Head attaches to final native neck segment");
        check(rig.joints().stream().anyMatch(j -> rig.body(j.child()).name().equals("left_wing_tip")
                && rig.body(j.parent()).name().equals("left_wing")), "Wing tip retains native hinge ancestry");
        for (int tick = 0; tick < 80; tick++) { rig.tick(DisintegrationRig.EMPTY); check(rig.maxJointError() < 0.12, "Dragon chains remain connected"); }
    }
    private static void dragonPart(List<Part> parts, List<Face> faces, String name, int parent, Vec3 pivot) {
        int part = parts.size(); parts.add(new Part(name, parent, pivot));
        box(faces, part, pivot.add(0, 0.1, 0.05), new Vec3(0.17, 0.17, 0.25));
    }
    private static void generic() {
        List<Face> faces = new ArrayList<>(); box(faces, -1, Vec3.ZERO, new Vec3(0.5, 0.5, 0.5));
        Mesh generic = new Mesh(faces, List.of(), faces.size() * 4);
        DisintegrationRig rig = new DisintegrationRig(generic, new Vec3(0, 2, 0), new Vec3(0, 1, 0), 1, false);
        check(rig.degraded() && rig.bodies().size() == 1 && rig.joints().isEmpty(), "Geometry-only renderers use explicit generic degradation");
        check(!DisintegrationGeometry.patches(faces, 1).isEmpty(), "Generic fallback still dissolves actual surfaces");
        rig.tick(DisintegrationRig.EMPTY);
        check(rig.body(0).position(1).y > 2, "Generic fallback floats");
    }
    private static void tombstones() {
        check(DisintegrationTransaction.keepTombstone(false, false, true, 80), "Dragon hidden after mesh expires");
        check(DisintegrationTransaction.keepTombstone(false, false, true, 201), "Dragon hidden through native 200-tick death");
        check(!DisintegrationTransaction.keepTombstone(true, false, true, 10), "Native removal releases tombstone");
        check(!DisintegrationTransaction.keepTombstone(false, true, true, 10), "Revival releases native model");
        check(DisintegrationTransaction.keepTombstone(false, true, false, 200), "Allow bounded health/death sync delay");
        check(!DisintegrationTransaction.keepTombstone(false, true, false, 201), "Never hide a living entity indefinitely");
    }

    /** Exercises the production reload callback and registries without bootstrapping a Minecraft window.
     * Fixtures inject CPU snapshots only; actual dragon entities/material binding remain native QA. */
    @SuppressWarnings("unchecked")
    private static void resourceReloadLifecycle() throws ReflectiveOperationException {
        DisintegrationRenderer.clearWorld();
        Class<?> renderer = DisintegrationRenderer.class;
        Class<?> effectType = Class.forName(renderer.getName() + "$Effect");
        Class<?> tombstoneType = Class.forName(renderer.getName() + "$Tombstone");
        var effectConstructor = effectType.getDeclaredConstructors()[0];
        var tombstoneConstructor = tombstoneType.getDeclaredConstructors()[0];
        effectConstructor.setAccessible(true); tombstoneConstructor.setAccessible(true);
        Map<Integer, Object> effects = (Map<Integer, Object>)field(renderer, "EFFECTS").get(null);
        Map<Integer, Object> tombstones = (Map<Integer, Object>)field(renderer, "TOMBSTONES").get(null);
        Object world = new Object(), source = new Object();
        DisintegrationPayload p = prepare();
        DisintegrationTransaction committed = new DisintegrationTransaction(world, source, p);
        committed.captured(true); committed.apply(world, source, p.withStage(DisintegrationPayload.Stage.COMMIT));
        DisintegrationTransaction pending = new DisintegrationTransaction(world, source, p);
        pending.captured(true);
        Object active = effectConstructor.newInstance(null, committed);
        Object prepared = effectConstructor.newInstance(null, pending);
        Object marker = tombstoneConstructor.newInstance(null, committed, true);
        Mesh mesh = humanoid();
        List<Patch> patches = DisintegrationGeometry.patches(mesh.faces(), p.seed());
        DisintegrationRig rig = new DisintegrationRig(mesh, p.origin(), p.direction(), p.seed(), false);
        for (int tick = 0; tick < 30; tick++) rig.tick(DisintegrationRig.EMPTY);
        field(effectType, "rig").set(active, rig);
        field(effectType, "patches").set(active, patches);
        field(effectType, "vertices").setInt(active, patches.size() * 3);
        field(effectType, "age").setLong(active, 30);
        field(effectType, "simulated").setInt(active, 30);
        field(effectType, "lastThreshold").setDouble(active, 0.2);
        effects.put(37, active); effects.put(38, prepared); tombstones.put(37, marker);
        field(renderer, "storedVertices").setInt(null, patches.size() * 3);
        field(renderer, "highestPrepareSequence").setLong(null, p.sequence());
        try {
            Vec3 position = rig.body(0).position(1);
            var rotation = rig.body(0).rotation(1);
            for (int reload = 0; reload < 3; reload++) {
                Object previousLayers = field(effectType, "layers").get(active);
                DisintegrationClientResources.reload(null); // Actual RegisterShadersEvent subscriber path.
                Map<Integer, Map<RenderType, List<Patch>>> layers =
                        (Map<Integer, Map<RenderType, List<Patch>>>)field(effectType, "layers").get(active);
                check(layers != previousLayers && layers.values().stream().flatMap(m -> m.values().stream())
                        .mapToInt(List::size).sum() == patches.size(), "Reload refreshes all material routing");
                check(effects.get(37) == active && tombstones.get(37) == marker, "Reload preserves committed snapshot and hide marker");
                check(field(effectType, "rig").get(active) == rig && field(effectType, "patches").get(active) == patches,
                        "Reload cannot recapture the dying model or replace its posed geometry");
                check(rig.body(0).position(1).equals(position) && rig.body(0).rotation(1).equals(rotation),
                        "Reload retains exact articulated pose");
                check(field(effectType, "age").getLong(active) == 30 && field(effectType, "simulated").getInt(active) == 30
                        && field(effectType, "lastThreshold").getDouble(active) == 0.2, "Reload cannot restart dissolution or motes");
                check(field(renderer, "storedVertices").getInt(null) == patches.size() * 3
                        && field(renderer, "highestPrepareSequence").getLong(null) == p.sequence(), "Reload preserves budgets and replay protection");
                check(committed.hides(world, source, p.uuid(), p.entityId()), "Committed identity still hides after reload");
                check(!committed.apply(world, source, p.withStage(DisintegrationPayload.Stage.CANCEL)), "Reload cannot reopen terminal transaction");
                check(effects.get(38) == prepared && !pending.hides(world, source, p.uuid(), p.entityId()),
                        "Reload preserves PREPARE without hiding");
            }
            check(pending.apply(world, source, p.withStage(DisintegrationPayload.Stage.CANCEL))
                    && !pending.apply(world, source, p.withStage(DisintegrationPayload.Stage.COMMIT)), "Cancel after reload remains terminal");
            DisintegrationTransaction lateCommit = new DisintegrationTransaction(world, source, p);
            lateCommit.captured(true);
            effects.put(38, effectConstructor.newInstance(null, lateCommit));
            DisintegrationClientResources.reload(null);
            check(lateCommit.apply(world, source, p.withStage(DisintegrationPayload.Stage.COMMIT))
                    && lateCommit.hides(world, source, p.uuid(), p.entityId()), "Matching COMMIT still succeeds after reload");
            effects.clear(); field(renderer, "storedVertices").setInt(null, 0); // Native tick80 geometry expiry fixture.
            for (long age : new long[]{80, 120, 199, 201}) {
                DisintegrationClientResources.reload(null);
                check(tombstones.get(37) == marker && committed.hides(world, source, p.uuid(), p.entityId())
                        && DisintegrationTransaction.keepTombstone(false, false, true, age),
                        "Vertex-free dragon hide survives reload through native removal, age=" + age);
                check(effects.isEmpty() && field(renderer, "storedVertices").getInt(null) == 0, "Reload never recreates expired geometry");
            }
            check(!DisintegrationTransaction.keepTombstone(true, false, true, 202), "Native removal still releases reloaded marker");
            DisintegrationRenderer.clearWorld();
            check(effects.isEmpty() && tombstones.isEmpty() && field(renderer, "highestPrepareSequence").getLong(null) == 0,
                    "Actual world/disconnect cleanup still clears identity");
        } finally { DisintegrationRenderer.clearWorld(); }
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name); field.setAccessible(true); return field;
    }
    private static void nativeMixinDescriptors() {
        List<String> modelMethods = methods("net/minecraft/client/model/geom/ModelPart.class");
        check(modelMethods.contains("getChild(Ljava/lang/String;)Lnet/minecraft/client/model/geom/ModelPart;"),
                "Native ModelPart naming injection descriptor exists");
        check(modelMethods.contains("render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"),
                "Native ModelPart posed capture overload is exact");
        List<String> worldMethods = methods("net/minecraft/client/renderer/LevelRenderer.class");
        check(worldMethods.contains("renderEntity(Lnet/minecraft/world/entity/Entity;DDDFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V"),
                "Native world-only takeover descriptor is exact");
    }
    private static List<String> methods(String resource) {
        List<String> methods = new ArrayList<>();
        try (InputStream in = DisintegrationDeterministicTest.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) throw new AssertionError("Missing pinned native class " + resource);
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                    methods.add(name + desc); return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (IOException e) { throw new AssertionError(e); }
        return methods;
    }
    private static void anatomies() {
        for (String[] names : List.of(
                new String[]{"body", "head", "left_hind_leg", "right_hind_leg", "left_front_leg", "right_front_leg"},
                new String[]{"body", "head", "leg0", "leg1", "leg2", "leg3", "leg4", "leg5", "leg6", "leg7"},
                new String[]{"body", "head", "left_wing", "right_wing", "tail"},
                new String[]{"body", "tail", "left_fin", "right_fin", "back_fin"})) {
            List<Part> parts = new ArrayList<>(); List<Face> faces = new ArrayList<>();
            for (int i = 0; i < names.length; i++) {
                Vec3 pivot = i == 0 ? new Vec3(0, 2, 0) : new Vec3((i % 2 == 0 ? -1 : 1) * 0.4, 2, (i - 1) * 0.22);
                parts.add(new Part(names[i], -1, pivot));
                box(faces, i, pivot.add(0, -0.15, 0), i == 0 ? new Vec3(0.3, 0.3, 0.4) : new Vec3(0.1, 0.2, 0.1));
            }
            DisintegrationRig rig = new DisintegrationRig(new Mesh(faces, parts, faces.size() * 4),
                    Vec3.ZERO, new Vec3(0, 1, 0), 7, false);
            check(!rig.degraded() && rig.bodies().size() == names.length && rig.joints().size() == names.length - 1,
                    "Quadruped/multileg/flying/aquatic native hierarchies produce distinct constrained limbs");
            for (int tick = 0; tick < 80; tick++) {
                rig.tick(DisintegrationRig.EMPTY);
                check(rig.maxJointError() < 0.08, "General anatomical constraints remain connected");
            }
        }
    }
    /** Native client QA entry; RenderType initializes native registries, so this requires the running game. */
    public static int nativePosedCapture() {
        int before = assertions;
        MeshDefinition definition = new MeshDefinition();
        definition.getRoot().addOrReplaceChild("body", CubeListBuilder.create().texOffs(0, 0)
                .addBox(-4, 0, -2, 8, 12, 4), PartPose.ZERO);
        definition.getRoot().addOrReplaceChild("left_arm", CubeListBuilder.create().texOffs(16, 16)
                .addBox(-1, 0, -1, 4, 12, 4), PartPose.offsetAndRotation(5, 2, 0, 0, 0, (float)Math.PI / 2));
        ModelPart root = LayerDefinition.create(definition, 64, 64).bakeRoot();
        ModelPart body = root.getChild("body"), arm = root.getChild("left_arm");
        // The plain JVM has no Mixin transformer; invoke the two production callbacks explicitly around native draws.
        DisintegrationCapture.name(body, "body"); DisintegrationCapture.name(arm, "left_arm");
        RenderType skin = RenderType.entityCutoutNoCull(ResourceLocation.withDefaultNamespace("textures/entity/steve.png"));
        RenderType eyes = RenderType.eyes(ResourceLocation.withDefaultNamespace("textures/entity/enderman/enderman_eyes.png"));
        DisintegrationCapture capture = new DisintegrationCapture(false);
        PoseStack pose = new PoseStack();
        pose.translate(0.25, 1.5, -0.5);
        capture.begin();
        try {
            for (RenderType material : List.of(skin, eyes)) {
                for (ModelPart part : List.of(body, arm)) {
                    DisintegrationCapture.enter(part, Map.of(), pose);
                    try { part.render(pose, capture.getBuffer(material), 0x00f000a0, 3 << 16, 0xffddbb99); }
                    finally { DisintegrationCapture.exit(); }
                }
            }
        } finally { capture.end(); }
        Mesh mesh = capture.finish();
        check(mesh != null && mesh.vertices() == 96 && mesh.faces().size() == 24, "Actual native cubes captured in two material passes");
        check(mesh.parts().size() == 2, "Repeated emissive layer uses the same two physical joints");
        check(mesh.faces().stream().filter(f -> f.material() == skin).count() == 12, "Captured native skin material retained");
        check(mesh.faces().stream().filter(f -> f.material() == eyes).count() == 12, "Captured native emissive pass retained");
        List<Vertex> armVertices = mesh.faces().stream().filter(f -> f.part() == 1).flatMap(f -> f.vertices().stream()).toList();
        double minX = armVertices.stream().mapToDouble(v -> v.position().x).min().orElseThrow();
        close(minX, 0.25 + 5.0 / 16 - 12.0 / 16, 1.0e-6, "Captured arm includes real current 90 degree joint pose");
        close(mesh.parts().get(1).pivot().distanceTo(new Vec3(0.25 + 5.0 / 16, 1.5 + 2.0 / 16, -0.5)),
                0, 1.0e-6, "Native transformed joint pivot captured");
        for (Face face : mesh.faces()) for (Vertex vertex : face.vertices()) {
            check(vertex.overlay() == 10 << 16, "Transient hurt overlay stripped without changing material");
            check(vertex.light() == 0x00f000a0 && vertex.color() == 0xffddbb99, "Native packed light and color retained");
            close(vertex.normal().length(), 1, 1.0e-6, "Native posed unit normals retained");
            check(Float.isFinite(vertex.u()) && Float.isFinite(vertex.v()), "Native UV retained");
        }
        DisintegrationCapture malformed = new DisintegrationCapture(false);
        malformed.getBuffer(skin).addVertex(Float.NaN, 0, 0);
        check(malformed.finish() == null, "Malformed native capture rejects whole mesh");
        DisintegrationCapture overflow = new DisintegrationCapture(false);
        var sink = overflow.getBuffer(skin);
        for (int i = 0; i <= DisintegrationCapture.MAX_VERTICES; i++) sink.addVertex(0, 0, 0);
        check(overflow.finish() == null, "Oversize native capture cannot hide a truncated model");
        return assertions - before;
    }
    private static void box(List<Face> out, int part, Vec3 c, Vec3 h) {
        Vertex[] v = new Vertex[8];
        for (int i = 0; i < 8; i++) v[i] = vertex(c.x + ((i & 1) == 0 ? -h.x : h.x),
                c.y + ((i & 2) == 0 ? -h.y : h.y), c.z + ((i & 4) == 0 ? -h.z : h.z));
        int[][] faces = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 4, 5, 1}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 5, 7, 3}};
        for (int[] face : faces) out.add(new Face(null, part, List.of(v[face[0]], v[face[1]], v[face[2]], v[face[3]])));
    }
    private static void close(double a, double b, double epsilon, String message) { check(Math.abs(a - b) <= epsilon, message + ": " + a + " vs " + b); }
    private static void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
    private static void rejects(Runnable work) {
        boolean rejected = false;
        try { work.run(); } catch (IllegalArgumentException | IndexOutOfBoundsException expected) { rejected = true; }
        check(rejected, "Malformed protocol data must reject");
    }
}
