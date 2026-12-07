package dev.likeazusa2.mekanismarmory.client.quantum;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.network.QuantumCutPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Client-only visual fragments for a confirmed quantum cut.
 *
 * <p>The already-posed render mesh of a dying entity is captured once inside the world render pass through its
 * own registered renderer, clipped against the frozen release plane, and drawn as two independently moving
 * halves plus shaded cap triangles. Nothing here replaces the native model until a real split exists: a missing
 * source, an unsupported or malformed vertex format, an empty or over-budget capture, a capture error and a
 * missed plane all leave the original model visible and emit no replacement particles.</p>
 *
 * <p>Replacement is world-only: only {@link net.minecraft.client.renderer.LevelRenderer}'s entity pass is
 * affected, so inventories, GUIs and entity previews are untouched. All state is dropped when the client level
 * identity, connection or resource reload changes; snapshots that captured successfully survive the native
 * entity removal until they expire.</p>
 *
 * <p>Any conventionally rendered living entity is sliced the same way, including capturable multipart parents
 * such as the vanilla EnderDragon: its real registered renderer, pose, material layers and UVs are used as
 * captured, never a replacement model. A long native death (the dragon's 200-tick animation, any other
 * long death) outlives the {@value #MAX_AGE}-tick fragment lifetime, so a successful hide is carried past mesh
 * expiry by a lightweight instance+UUID+world-epoch tombstone that holds no vertices. Native ticking, damage,
 * loot, experience and the dragon fight are never touched; the world-only hide simply suppresses the
 * renderer-owned corpse once the cut owns the visuals.</p>
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class QuantumFragments {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_CUTS = 16;
    private static final int MAX_STORED_VERTICES = 262_144;
    /** Reference lifetime of one cut, in client ticks. */
    private static final int MAX_AGE = 60;
    /** Frames/ticks allowed for the first capture attempt before the cut is abandoned. */
    private static final int CAPTURE_WINDOW = 5;
    /** Reject payloads whose pre-death anchor is implausibly far from the local clock. */
    private static final long MAX_START_TICK_SKEW = 600L;
    /**
     * Bound of the vertex-free corpse tombstones. A slot is reserved before a successful hide; at capacity a new
     * cut is refused so the native model stays visible, and an older successful hide is never evicted.
     */
    private static final int MAX_TOMBSTONES = MAX_CUTS;
    /**
     * How long a still-living entity may stay hidden while its death packet/health sync is in flight. The value is
     * the longest native death animation used here, after which an entity that never died is shown again.
     */
    private static final int DEATH_SYNC_WINDOW = 200;
    private static final int CAP_BUFFER_SIZE = 4096;
    private static final Map<Integer, Cut> CUTS = new LinkedHashMap<>();
    private static final Map<Integer, Tombstone> TOMBSTONES = new LinkedHashMap<>();
    private static final Set<LivingEntity> HIDDEN = Collections.newSetFromMap(new IdentityHashMap<>());
    private static ClientLevel level;
    private static int storedVertices;
    /** Incremented on every world reset so no in-flight capture can resurrect a cleared session. */
    private static int epoch;
    private static ByteBufferBuilder capBuffer;
    private static MultiBufferSource.BufferSource capBuffers;
    private static RenderType fallbackCapType;

    private QuantumFragments() {
    }

    /** Queues one confirmed cut. Called on the client thread from the network handler. */
    public static void queue(QuantumCutPayload payload) {
        ClientLevel current = Minecraft.getInstance().level;
        setLevel(current);
        if (current == null || payload == null) return;
        if (!valid(payload, current)) return;

        Vec3 point = new Vec3(payload.x(), payload.y(), payload.z());
        Vec3 normal = new Vec3(payload.normalX(), payload.normalY(), payload.normalZ());
        Vec3 swipe = new Vec3(payload.directionX(), payload.directionY(), payload.directionZ());
        if (!finite(point) || !finite(normal) || normal.lengthSqr() < 1.0e-8) return;
        normal = normal.normalize();
        if (!finite(swipe) || swipe.lengthSqr() < 1.0e-8) {
            // A degenerate swipe direction must not produce NaN velocities; derive a lateral axis instead.
            Vec3 lateral = Math.abs(normal.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
            swipe = lateral.cross(normal);
        }
        swipe = swipe.normalize();

        // Every capturable entity goes through its own registered renderer, multipart parents included. A model
        // that cannot be captured simply keeps its native visuals; nothing is hidden or replaced up front.
        if (CUTS.size() >= MAX_CUTS) return;
        if (!(current.getEntity(payload.entityId()) instanceof LivingEntity source)) {
            // The native entity is already gone, so there is no posed mesh left to capture.
            return;
        }
        if (!source.getUUID().equals(payload.entityUuid()) || source.isInvisible()) return;
        if (CUTS.containsKey(source.getId()) || HIDDEN.contains(source)) return;
        CUTS.put(source.getId(), new Cut(source, payload.entityUuid(), point, normal, swipe, epoch));
    }

    /**
     * Called from the world entity pass {@code HEAD}, i.e. before the native corpse is drawn. {@return whether the
     * native model must be skipped this frame}
     *
     * <p>The first eligible frame captures the posed mesh here, so a successful split suppresses the native model
     * in the same frame that its fragments are drawn later in {@link #render}. Until a real split exists the native
     * model keeps rendering, so a failed capture never cancels anything. The native path from
     * {@code LevelRenderer.renderEntity} to {@code EntityRenderDispatcher.render} invokes the registered renderer
     * directly and does not call back into this hook (pinned native mirrors 1248-1270 and 150-159), which matches
     * the reference capture-at-replacement-entry order. The per-cut guard still prevents a recursive recapture if a
     * third-party renderer does re-enter this world pass; it is restored in {@code finally}.</p>
     */
    public static boolean replaceWorldModel(LivingEntity source, float partialTick) {
        setLevel(Minecraft.getInstance().level);
        Cut cut = CUTS.get(source.getId());
        if (cut == null || cut.source != source || cut.epoch != epoch) return HIDDEN.contains(source);
        if (!cut.uuid.equals(source.getUUID())) return false;
        if (cut.fragments == null && !cut.attempted && !cut.capturing) {
            capture(cut, partialTick);
        }
        return HIDDEN.contains(source);
    }

    /** Drops every snapshot, hidden flag, counter and the dedicated cap buffer. */
    public static void clearWorld() {
        epoch++;
        CUTS.clear();
        TOMBSTONES.clear();
        HIDDEN.clear();
        storedVertices = 0;
        level = null;
        releaseCapBuffers();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        setLevel(Minecraft.getInstance().level);
        if (level == null) return;
        Iterator<Cut> iterator = CUTS.values().iterator();
        while (iterator.hasNext()) {
            Cut cut = iterator.next();
            if (cut.epoch != epoch) {
                remove(iterator, cut);
                continue;
            }
            boolean dead = !cut.source.isAlive();
            if (dead) cut.observedDeath = true;
            if (!dead && cut.observedDeath && !cut.source.isRemoved()) {
                // The entity survived the reported cut; show it again rather than a stale fragment.
                TOMBSTONES.remove(cut.source.getId());
                HIDDEN.remove(cut.source);
                remove(iterator, cut);
                continue;
            }
            if (meshExpired(++cut.age, cut.fragments != null, cut.attempted)) {
                remove(iterator, cut);
                continue;
            }
            if (cut.fragments != null) {
                for (Fragment fragment : cut.fragments) fragment.motion.tick(level);
            }
        }
        tickTombstones();
        HIDDEN.removeIf(entity -> entity.isRemoved()
                || entity.isAlive() && !CUTS.containsKey(entity.getId()) && !keepsHidden(entity));
    }

    /**
     * Advances the vertex-free corpse-hide tombstones. A tombstone only ever exists after a real capture and a
     * committed hide, so a failed capture can never hide a native model.
     */
    private static void tickTombstones() {
        Iterator<Tombstone> iterator = TOMBSTONES.values().iterator();
        while (iterator.hasNext()) {
            Tombstone tombstone = iterator.next();
            LivingEntity entity = tombstone.entity;
            boolean removed = entity.isRemoved();
            boolean alive = entity.isAlive();
            if (!alive) tombstone.deathObserved = true;
            tombstone.age++;
            switch (decideTombstone(tombstone.epoch, epoch, tombstone.uuid, entity.getUUID(),
                    entity.getId() == tombstone.entityId, removed, alive, tombstone.deathObserved, tombstone.age)) {
                case KEEP_HIDDEN -> HIDDEN.add(entity);
                case RELEASE_NATIVE -> {
                    HIDDEN.remove(entity);
                    iterator.remove();
                }
                case DROP -> {
                    HIDDEN.remove(entity);
                    iterator.remove();
                }
            }
        }
    }

    /**
     * Pure decision for one corpse-hide tombstone, so the lifecycle can be asserted headlessly.
     *
     * <p>{@code age} counts client ticks since the successful capture. A dead entity that is still present stays
     * hidden for its whole native death animation (the dragon's 200 ticks, any longer death) even though the
     * fragment mesh is gone after 60 ticks; an entity that comes back alive after a death was observed is a
     * genuine revival and is released; an entity that never died is released once the death sync window has
     * passed; a UUID/instance/epoch mismatch releases nothing but its own marker so no other entity can inherit
     * the hide.</p>
     */
    static TombstoneDecision decideTombstone(int tombstoneEpoch, int worldEpoch, UUID observedUuid,
                                             UUID currentUuid, boolean sameInstance, boolean removed,
                                             boolean alive, boolean deathObserved, int age) {
        if (tombstoneEpoch != worldEpoch) return TombstoneDecision.DROP;
        if (!sameInstance || observedUuid == null || !observedUuid.equals(currentUuid)) {
            return TombstoneDecision.DROP;
        }
        if (removed) return TombstoneDecision.DROP;
        if (alive) {
            // A death was already observed: the same instance is alive again, so it must be visible.
            if (deathObserved) return TombstoneDecision.RELEASE_NATIVE;
            // No death yet: tolerate the client health sync delay, but never hide forever.
            return age > DEATH_SYNC_WINDOW ? TombstoneDecision.RELEASE_NATIVE : TombstoneDecision.KEEP_HIDDEN;
        }
        return TombstoneDecision.KEEP_HIDDEN;
    }

    /** Pure fragment-age gate: {@return whether this cut must drop its mesh} */
    static boolean meshExpired(int age, boolean captured, boolean attempted) {
        return age >= MAX_AGE || !captured && (attempted || age > CAPTURE_WINDOW);
    }

    /**
     * Pure capture gate. A native model may only be hidden once a real two-sided split exists and its vertices fit
     * the shared store budget, so a capture failure or an over-budget mesh leaves the native model visible.
     */
    static boolean mayHide(boolean splitAccepted, int vertices, int usedVertices) {
        if (!splitAccepted || vertices <= 0) return false;
        return vertices <= MAX_STORED_VERTICES - usedVertices;
    }

    /** Pure tombstone gate: only an entity that was actually hidden keeps a post-mesh tombstone. */
    static boolean mayTombstone(boolean hidden) {
        return hidden;
    }

    /**
     * Pure tombstone capacity gate. {@return whether one more successful corpse hide may reserve a slot}
     *
     * <p>The reservation happens <em>before</em> a hide is committed. At capacity a new cut is refused and its
     * native model stays visible; an existing successful hide is never evicted for a newer cut.</p>
     */
    static boolean tombstoneCapacity(int reserved) {
        return reserved >= 0 && reserved < MAX_TOMBSTONES;
    }

    @SubscribeEvent
    public static void levelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) clearWorld();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clearWorld();
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        setLevel(mc.level);
        if (level == null || CUTS.isEmpty()) return;

        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource buffers = mc.renderBuffers().bufferSource();
        RenderType capType = QuantumCutMaterial.capType();
        VertexConsumer caps = null;
        if (capType != null) {
            if (capBuffers == null) {
                capBuffer = new ByteBufferBuilder(CAP_BUFFER_SIZE);
                capBuffers = MultiBufferSource.immediate(capBuffer);
            }
            caps = capBuffers.getBuffer(capType);
        }
        PoseStack pose = event.getPoseStack();
        try {
            for (Cut cut : CUTS.values()) {
                if (cut.epoch != epoch) continue;
                if (cut.fragments == null && !cut.attempted) {
                    // Fallback for entities this frame's entity pass culled: no HEAD hook ran, but the cut must
                    // still be attempted and then drawn after the native pass.
                    capture(cut, partialTick);
                }
                if (cut.fragments == null) continue;
                for (Fragment fragment : cut.fragments) {
                    if (event.getFrustum().isVisible(fragment.motion.bounds().inflate(0.75))) {
                        fragment.render(pose, buffers, caps, camera, partialTick);
                    }
                }
            }
        } finally {
            if (caps != null) {
                float seconds = (float) ((level.getGameTime() + (double) partialTick) / 20.0);
                QuantumCutMaterial.setTime(seconds);
                capBuffers.endBatch();
            }
        }
    }

    /**
     * Attempts the one capture of a cut. The per-cut in-progress flag is a narrow re-entry boundary: a renderer
     * that somehow reaches the world pass again during this capture cannot recursively recapture, and the flag is
     * always restored. {@code attempted} stays set, so a failed capture is not retried and never hides anything.
     */
    private static void capture(Cut cut, float partialTick) {
        if (cut.capturing) return;
        cut.attempted = true;
        cut.capturing = true;
        try {
            captureNow(cut, partialTick);
        } finally {
            cut.capturing = false;
        }
    }

    private static void captureNow(Cut cut, float partialTick) {
        LivingEntity source = cut.source;
        // A missing or hidden source is not an error: the native visuals simply remain untouched.
        if (source.isInvisible() || source.isRemoved()) return;
        Minecraft mc = Minecraft.getInstance();
        EntityRenderer<? super LivingEntity> renderer = mc.getEntityRenderDispatcher().getRenderer(source);
        Vec3 position = new Vec3(Mth.lerp(partialTick, source.xOld, source.getX()),
                Mth.lerp(partialTick, source.yOld, source.getY()),
                Mth.lerp(partialTick, source.zOld, source.getZ()));
        int light = mc.getEntityRenderDispatcher().getPackedLightCoords(source, partialTick);
        PoseStack local = new PoseStack();
        Vec3 offset = renderer.getRenderOffset(source, partialTick);
        local.translate(offset.x, offset.y, offset.z);

        boolean dragon = source instanceof EnderDragon;
        QuantumMeshCapture.DragonMaterials materials = dragon ? QuantumMeshCapture.dragonMaterials() : null;
        QuantumMeshCapture capture = materials == null ? new QuantumMeshCapture() : new QuantumMeshCapture(materials);
        int deathTime = source.deathTime;
        try {
            // The packet plane was computed before death. Capture the model without the vanilla death roll.
            // The dragon reads dragonDeathTime instead of deathTime, so its own field is never touched and the
            // renderer is captured exactly as it is posed this frame (skin base plus the death DECAL).
            if (!dragon) source.deathTime = 0;
            float yaw = Mth.lerp(partialTick, source.yRotO, source.getYRot());
            renderer.render(source, yaw, partialTick, local, capture, light);
        } catch (RuntimeException exception) {
            // An incompatible third-party renderer is not a crash here: it keeps its own native visuals.
            LOGGER.debug("Quantum mesh capture failed for renderer {}", renderer.getClass().getName(), exception);
            return;
        } finally {
            if (!dragon) source.deathTime = deathTime;
        }

        List<QuantumCutMesh.Face> faces = capture.finish();
        Vec3 anchor = cut.point.subtract(position);
        // One production entry for every captured entity: an exact valid plane always wins (an open wing-only
        // section stays exactly where it was requested and simply gets no fake cap), and only a real miss is fitted
        // along the unchanged normal to the captured geometry.
        QuantumCutMesh.Split split = QuantumCutMesh.splitCapturedModel(faces, anchor, cut.normal);
        boolean splitAccepted = split != null;
        int vertices = splitAccepted ? vertexCount(split.positive()) + vertexCount(split.negative()) : 0;
        if (!mayHide(splitAccepted, vertices, storedVertices)) return;
        // Reserve the bounded tombstone slot BEFORE the hide is committed. At capacity this new cut is refused and
        // its native model stays visible; an older successful hide is never evicted for a newer cut.
        if (!tombstoneCapacity(TOMBSTONES.size())) return;
        if (split.planeOffset() != 0) {
            LOGGER.debug("Quantum cut plane fitted by {} blocks for entity {}", split.planeOffset(),
                    source.getUUID());
        }
        cut.fragments = List.of(new Fragment(split.positive(), position, cut.normal, cut.swipe, 1),
                new Fragment(split.negative(), position, cut.normal, cut.swipe, -1));
        cut.vertices = vertices;
        storedVertices += vertices;
        // Commit the hide only now that a real split exists, in the tombstone slot reserved above.
        HIDDEN.add(source);
        if (mayTombstone(HIDDEN.contains(source))) {
            // A long native death is still running when the fragments expire: the vertex-free tombstone carries
            // the world-only hide past mesh expiry for this exact instance/UUID/world epoch.
            TOMBSTONES.put(source.getId(), new Tombstone(source, cut.uuid, epoch));
        }
    }

    private static int vertexCount(List<QuantumCutMesh.Face> faces) {
        int count = 0;
        for (QuantumCutMesh.Face face : faces) count += face.vertices().size();
        return count;
    }

    private static void remove(Iterator<Cut> iterator, Cut cut) {
        storedVertices -= cut.vertices;
        iterator.remove();
        // A still-present corpse stays alive=false after expiry, so the hidden flag must go unconditionally --
        // except for the exact entity a live tombstone still owns; that tombstone releases it in its own tick.
        if (!keepsHidden(cut.source)) HIDDEN.remove(cut.source);
    }

    /** {@return whether an exact-instance tombstone still owns this entity's hide marker} */
    private static boolean keepsHidden(LivingEntity entity) {
        Tombstone tombstone = TOMBSTONES.get(entity.getId());
        return tombstone != null && tombstone.entity == entity && tombstone.epoch == epoch;
    }

    private static void setLevel(ClientLevel current) {
        if (level == current) return;
        clearWorld();
        level = current;
    }

    /**
     * Ends the owned cap batch and frees its dedicated buffer. The vanilla render buffers, shaders and the
     * global buffer source are never touched here; only the instance this class created is closed.
     */
    private static void releaseCapBuffers() {
        MultiBufferSource.BufferSource buffers = capBuffers;
        ByteBufferBuilder buffer = capBuffer;
        capBuffers = null;
        capBuffer = null;
        if (buffers != null) {
            try {
                buffers.endBatch();
            } catch (RuntimeException exception) {
                LOGGER.debug("Unable to flush the quantum cap buffer", exception);
            }
        }
        if (buffer != null) {
            try {
                buffer.close();
            } catch (RuntimeException exception) {
                LOGGER.debug("Unable to release the quantum cap byte buffer", exception);
            }
        }
    }

    private static RenderType fallbackCapType() {
        if (fallbackCapType == null) {
            // Opaque, opaque-alpha fallback so cut faces stay visible when the dedicated shader is unavailable.
            fallbackCapType = RenderType.entitySolid(ResourceLocation.withDefaultNamespace("textures/misc/white.png"));
        }
        return fallbackCapType;
    }

    private static boolean valid(QuantumCutPayload payload, ClientLevel current) {
        if (payload.entityId() < 0 || payload.entityUuid() == null) return false;
        if (!Double.isFinite(payload.x()) || !Double.isFinite(payload.y()) || !Double.isFinite(payload.z())) {
            return false;
        }
        if (!bounded(payload.normalX()) || !bounded(payload.normalY()) || !bounded(payload.normalZ())) return false;
        if (!bounded(payload.directionX()) || !bounded(payload.directionY()) || !bounded(payload.directionZ())) {
            return false;
        }
        float width = payload.width();
        float height = payload.height();
        // The payload constructor already owns the upper dimension bound; only sanity is rechecked here.
        if (!Float.isFinite(width) || !Float.isFinite(height)) return false;
        if (width <= 0 || height <= 0) return false;
        if (payload.startTick() < 0L) return false;
        return Math.abs(current.getGameTime() - payload.startTick()) <= MAX_START_TICK_SKEW;
    }

    private static boolean bounded(float value) {
        return Float.isFinite(value) && Math.abs(value) <= 4.0F;
    }

    private static boolean finite(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    /** What one corpse-hide tombstone may do next; see {@link #decideTombstone}. */
    enum TombstoneDecision { KEEP_HIDDEN, RELEASE_NATIVE, DROP }

    /**
     * The vertex-free remainder of a successfully cut, still dying entity: exact instance, UUID, world epoch and
     * the death observation clock. It never stores faces, so an expired mesh cannot keep geometry alive, and it is
     * only ever created after a committed hide.
     */
    private static final class Tombstone {
        final LivingEntity entity;
        final int entityId;
        final UUID uuid;
        final int epoch;
        int age;
        boolean deathObserved;

        Tombstone(LivingEntity entity, UUID uuid, int epoch) {
            this.entity = entity;
            this.entityId = entity.getId();
            this.uuid = uuid;
            this.epoch = epoch;
        }
    }

    private static final class Cut {
        final LivingEntity source;
        final UUID uuid;
        final Vec3 point;
        final Vec3 normal;
        final Vec3 swipe;
        final int epoch;
        int age;
        int vertices;
        boolean attempted;
        /** Guards the one capture attempt against a renderer that re-enters the world pass. */
        boolean capturing;
        boolean observedDeath;
        List<Fragment> fragments;

        Cut(LivingEntity source, UUID uuid, Vec3 point, Vec3 normal, Vec3 swipe, int epoch) {
            this.source = source;
            this.uuid = uuid;
            this.point = point;
            this.normal = normal;
            this.swipe = swipe;
            this.epoch = epoch;
        }
    }

    private static final class Fragment {
        final QuantumFragmentMotion motion;
        final Map<RenderType, List<QuantumCutMesh.Face>> layers = new LinkedHashMap<>();
        final List<QuantumCutMesh.Face> caps = new ArrayList<>();

        Fragment(List<QuantumCutMesh.Face> faces, Vec3 origin, Vec3 normal, Vec3 swipe, int side) {
            List<Vec3> points = new ArrayList<>();
            for (QuantumCutMesh.Face face : faces) {
                if (face.cap()) {
                    caps.add(face);
                } else {
                    layers.computeIfAbsent(face.type(), key -> new ArrayList<>()).add(face);
                }
                for (QuantumCutMesh.Vertex vertex : face.vertices()) points.add(vertex.position());
            }
            motion = new QuantumFragmentMotion(origin, points, normal, swipe, side);
        }

        void render(PoseStack pose, MultiBufferSource buffers, VertexConsumer chaosCaps,
                    Vec3 camera, float partialTick) {
            pose.pushPose();
            try {
                Vec3 offset = motion.position(partialTick).subtract(camera);
                Vec3 pivot = motion.pivot();
                pose.translate(offset.x, offset.y, offset.z);
                pose.mulPose(motion.rotation(partialTick));
                pose.translate(-pivot.x, -pivot.y, -pivot.z);
                PoseStack.Pose transform = pose.last();
                for (Map.Entry<RenderType, List<QuantumCutMesh.Face>> entry : layers.entrySet()) {
                    RenderType layer = entry.getKey() == null ? fallbackCapType() : entry.getKey();
                    boolean quads = layer.mode() == VertexFormat.Mode.QUADS;
                    emitFaces(buffers.getBuffer(layer), quads, transform, entry.getValue());
                }
                // Every captured draw layer (skin, eyes, emissive, equipment) was emitted exactly once above with its
                // own material and UVs; only generated cap geometry is drawn through the cap path.
                if (caps.isEmpty()) return;
                if (chaosCaps != null) {
                    for (QuantumCutMesh.Face face : caps) emitChaosFace(chaosCaps, transform, face);
                } else {
                    RenderType fallback = fallbackCapType();
                    emitFaces(buffers.getBuffer(fallback), fallback.mode() == VertexFormat.Mode.QUADS,
                            transform, caps);
                }
            } finally {
                pose.popPose();
            }
        }

        private static void emitFaces(VertexConsumer consumer, boolean quads, PoseStack.Pose pose,
                                      List<QuantumCutMesh.Face> faces) {
            for (QuantumCutMesh.Face face : faces) {
                List<QuantumCutMesh.Vertex> vertices = face.vertices();
                emit(consumer, pose, vertices.get(0), vertices.get(0).color());
                emit(consumer, pose, vertices.get(1), vertices.get(1).color());
                emit(consumer, pose, vertices.get(2), vertices.get(2).color());
                if (quads) {
                    // A quad layer needs a fourth vertex; for a cap triangle this is the degenerate last
                    // corner, which rasterises as the single triangle we clipped.
                    emit(consumer, pose, vertices.get(vertices.size() - 1), vertices.get(vertices.size() - 1).color());
                } else if (vertices.size() == 4) {
                    // Triangle layers receive the clipped polygon as a fan across the shared 0-2 diagonal.
                    emit(consumer, pose, vertices.get(0), vertices.get(0).color());
                    emit(consumer, pose, vertices.get(2), vertices.get(2).color());
                    emit(consumer, pose, vertices.get(3), vertices.get(3).color());
                }
            }
        }

        private static void emit(VertexConsumer consumer, PoseStack.Pose pose, QuantumCutMesh.Vertex vertex,
                                 int color) {
            Vec3 position = vertex.position();
            Vec3 normal = vertex.normal();
            consumer.addVertex(pose, (float) position.x, (float) position.y, (float) position.z)
                    .setColor(color).setUv(vertex.u(), vertex.v())
                    .setOverlay(vertex.overlay()).setLight(vertex.light())
                    .setNormal(pose, (float) normal.x, (float) normal.y, (float) normal.z);
        }

        private static void emitChaosFace(VertexConsumer consumer, PoseStack.Pose pose,
                                          QuantumCutMesh.Face face) {
            List<QuantumCutMesh.Vertex> vertices = face.vertices();
            emitChaos(consumer, pose, vertices.get(0));
            emitChaos(consumer, pose, vertices.get(1));
            emitChaos(consumer, pose, vertices.get(2));
            if (vertices.size() == 4) {
                emitChaos(consumer, pose, vertices.get(0));
                emitChaos(consumer, pose, vertices.get(2));
                emitChaos(consumer, pose, vertices.get(3));
            }
        }

        private static void emitChaos(VertexConsumer consumer, PoseStack.Pose pose, QuantumCutMesh.Vertex vertex) {
            Vec3 position = vertex.position();
            consumer.addVertex(pose, (float) position.x, (float) position.y, (float) position.z)
                    .setUv(vertex.u(), vertex.v());
        }
    }
}
