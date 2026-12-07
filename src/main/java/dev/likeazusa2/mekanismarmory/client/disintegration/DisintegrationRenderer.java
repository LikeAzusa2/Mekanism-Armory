package dev.likeazusa2.mekanismarmory.client.disintegration;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Patch;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Sample;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Vertex;
import dev.likeazusa2.mekanismarmory.common.network.DisintegrationPayload;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.particles.DustParticleOptions;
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
import org.joml.Vector3f;
import org.slf4j.Logger;

/** Native renderer capture, articulated simulation, material-surface dissolution and exact-instance world takeover. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class DisintegrationRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int MAX_EFFECTS = 8;
    private static final int MAX_TOMBSTONES = 16;
    private static final int MAX_STORED_VERTICES = 262_144;
    private static final Map<Integer, Effect> EFFECTS = new LinkedHashMap<>();
    private static final Map<Integer, Tombstone> TOMBSTONES = new LinkedHashMap<>();
    private static ClientLevel level;
    private static int storedVertices;
    private static long highestPrepareSequence;

    private DisintegrationRenderer() {}

    /** Runs immediately on the client's main/render thread, before later removal packets in the same network drain. */
    public static void receive(DisintegrationPayload packet) {
        setLevel(Minecraft.getInstance().level);
        if (level == null || !level.dimension().location().equals(packet.dimension())) return;
        long age = level.getGameTime() - packet.startTick();
        if (age < -2 || age > 20) return;
        if (packet.stage() == DisintegrationPayload.Stage.PREPARE) {
            // The server sequences PREPARE globally and its connection is ordered. A high water mark bounds replay
            // protection without evicting old successful hides or keeping an unbounded UUID history.
            if (packet.sequence() <= highestPrepareSequence) return;
            highestPrepareSequence = packet.sequence();
            if (EFFECTS.size() >= MAX_EFFECTS || TOMBSTONES.size() >= MAX_TOMBSTONES) return;
            if (!(level.getEntity(packet.entityId()) instanceof LivingEntity source)
                    || !source.getUUID().equals(packet.uuid()) || source.isInvisible() || source.isRemoved()) return;
            Effect existing = EFFECTS.get(source.getId());
            if (existing != null && existing.source == source
                    && existing.transaction.state() == DisintegrationTransaction.State.COMMITTED) return;
            if (existing != null) remove(existing);
            Tombstone hidden = TOMBSTONES.get(source.getId());
            if (hidden != null && hidden.source == source) return;
            Effect effect = new Effect(source, new DisintegrationTransaction(level, source, packet));
            EFFECTS.put(source.getId(), effect);
            capture(effect);
            return;
        }
        Effect effect = EFFECTS.get(packet.entityId());
        if (effect == null || !effect.transaction.apply(level, effect.source, packet)) return;
        if (packet.stage() == DisintegrationPayload.Stage.CANCEL) { remove(effect); return; }
        if (effect.rig == null || effect.layers == null || TOMBSTONES.size() >= MAX_TOMBSTONES) { remove(effect); return; }
        // Slot reservation precedes hide. Long native dragon death owns a vertex-free marker after tick 80.
        TOMBSTONES.put(effect.source.getId(), new Tombstone(effect.source, effect.transaction, !effect.source.isAlive()));
        LOGGER.debug("Committed disintegration {} sequence {}, {} bodies, {} joints, degraded={}",
                packet.uuid(), packet.sequence(), effect.rig.bodies().size(), effect.rig.joints().size(), effect.rig.degraded());
    }

    private static void capture(Effect effect) {
        LivingEntity source = effect.source;
        Minecraft mc = Minecraft.getInstance();
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        EntityRenderer<? super LivingEntity> renderer = mc.getEntityRenderDispatcher().getRenderer(source);
        DisintegrationCapture capture = new DisintegrationCapture(source instanceof EnderDragon);
        PoseStack pose = new PoseStack();
        Vec3 offset = renderer.getRenderOffset(source, partial);
        pose.translate(offset.x, offset.y, offset.z);
        int savedDeathTime = source.deathTime;
        try {
            capture.begin();
            if (!(source instanceof EnderDragon)) source.deathTime = 0;
            renderer.render(source, Mth.lerp(partial, source.yRotO, source.getYRot()), partial, pose, capture,
                    mc.getEntityRenderDispatcher().getPackedLightCoords(source, partial));
            DisintegrationCapture.Mesh mesh = capture.finish();
            if (mesh == null) return;
            DisintegrationPayload identity = effect.transaction.identity();
            List<Patch> patches = DisintegrationGeometry.patches(mesh.faces(), identity.seed());
            int vertices = patches.size() * 3;
            if (vertices <= 0 || vertices > MAX_STORED_VERTICES - storedVertices) return;
            DisintegrationRig rig = new DisintegrationRig(mesh, identity.origin(), identity.direction(), identity.seed(),
                    source instanceof EnderDragon);
            effect.rig = rig; effect.layers = materialLayers(rig, patches); effect.vertices = vertices;
            effect.patches = patches;
            storedVertices += vertices;
            effect.transaction.captured(true);
            LOGGER.debug("Prepared disintegration {}: {} captured vertices, {} patches, {} joints",
                    identity.uuid(), mesh.vertices(), patches.size(), rig.joints().size());
        } catch (RuntimeException exception) {
            LOGGER.debug("Disintegration capture rejected renderer {}; native model retained", renderer.getClass().getName(), exception);
            if (effect.vertices > 0) { storedVertices -= effect.vertices; effect.vertices = 0; }
            effect.rig = null; effect.layers = null; effect.patches = null;
            effect.transaction.captured(false);
        } finally {
            source.deathTime = savedDeathTime;
            capture.end();
        }
    }

    public static boolean hides(LivingEntity source) {
        setLevel(Minecraft.getInstance().level);
        Tombstone tombstone = TOMBSTONES.get(source.getId());
        return tombstone != null && tombstone.transaction.hides(level, source, source.getUUID(), source.getId())
                && source.level() == level && !source.isRemoved();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        setLevel(Minecraft.getInstance().level);
        if (level == null || Minecraft.getInstance().isPaused()) return;
        Iterator<Effect> effects = EFFECTS.values().iterator();
        while (effects.hasNext()) {
            Effect effect = effects.next();
            effect.age = Math.max(effect.age, Math.max(0, level.getGameTime() - effect.transaction.identity().startTick()));
            if (effect.transaction.state() != DisintegrationTransaction.State.COMMITTED) {
                if (effect.age > 20) { storedVertices -= effect.vertices; effects.remove(); }
                continue;
            }
            if (effect.age >= 80 || effect.layers == null) { storedVertices -= effect.vertices; effects.remove(); continue; }
            // At most four missed ticks are simulated per client tick. No unbounded wall-clock catch-up loop.
            for (int step = 0; step < 4 && effect.simulated < effect.age; step++, effect.simulated++) {
                effect.rig.tick(new DisintegrationTerrain(level));
            }
            motes(effect);
        }
        Iterator<Tombstone> tombstones = TOMBSTONES.values().iterator();
        while (tombstones.hasNext()) {
            Tombstone tombstone = tombstones.next();
            LivingEntity source = tombstone.source;
            boolean dead = !source.isAlive();
            tombstone.observedDeath |= dead;
            long age = Math.max(0, level.getGameTime() - tombstone.transaction.identity().startTick());
            if (source.level() != level || !tombstone.transaction.hides(level, source, source.getUUID(), source.getId())
                    || !DisintegrationTransaction.keepTombstone(source.isRemoved(), !dead, tombstone.observedDeath, age)) {
                tombstones.remove();
                Effect active = EFFECTS.get(source.getId());
                if (active != null && active.source == source && !source.isRemoved()) remove(active);
            }
        }
    }

    private static void motes(Effect effect) {
        double threshold = DisintegrationGeometry.threshold(effect.age);
        if (threshold <= effect.lastThreshold) return;
        int emitted = 0;
        for (int i = 0; i < effect.patches.size() && emitted < 3; i++) {
            Patch patch = effect.patches.get(i);
            if ((DisintegrationGeometry.mix(i ^ effect.transaction.identity().seed()) & 15) != 0) continue;
            if (patch.field() <= effect.lastThreshold || patch.field() > threshold) continue;
            int body = patch.part() < 0 ? effect.rig.closestBody(patch.center()) : effect.rig.bodyFor(patch.part());
            Vec3 p = effect.rig.body(body).transform(patch.center(), 1);
            level.addParticle(new DustParticleOptions(new Vector3f(1, 0.64F, 0.24F), 0.55F),
                    p.x, p.y, p.z, 0, 0.025, 0);
            emitted++;
        }
        effect.lastThreshold = threshold;
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        setLevel(Minecraft.getInstance().level);
        if (level == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        PoseStack pose = event.getPoseStack();
        for (Effect effect : EFFECTS.values()) {
            if (effect.layers == null || effect.transaction.state() != DisintegrationTransaction.State.COMMITTED) continue;
            double age = Math.max(effect.age, Math.max(0, level.getGameTime() - effect.transaction.identity().startTick())) + partial;
            if (age >= 80) continue;
            double threshold = DisintegrationGeometry.threshold(age);
            for (var bodyLayers : effect.layers.entrySet()) {
                DisintegrationRig.Body body = effect.rig.body(bodyLayers.getKey());
                if (!event.getFrustum().isVisible(body.bounds().inflate(0.5))) continue;
                pose.pushPose();
                try {
                    Vec3 p = body.position(partial).subtract(camera), center = body.center();
                    pose.translate(p.x, p.y, p.z);
                    pose.mulPose(body.rotation(partial));
                    pose.translate(-center.x, -center.y, -center.z);
                    for (var layer : bodyLayers.getValue().entrySet()) {
                        VertexConsumer consumer = buffers.getBuffer(layer.getKey());
                        boolean quad = layer.getKey().mode() == VertexFormat.Mode.QUADS;
                        for (Patch patch : layer.getValue()) {
                            List<Sample> polygon = DisintegrationGeometry.clip(patch.vertices(), threshold, true);
                            emitSurface(consumer, pose.last(), polygon, quad);
                        }
                    }
                    // A narrow additive band follows the actual clipped contour; it never tints/fades the whole model.
                    if (age < 6 || age >= 20 && age < 70) {
                        double edge = age < 6 ? 0.15 + age * 0.11 : threshold;
                        VertexConsumer glow = buffers.getBuffer(RenderType.lightning());
                        for (List<Patch> patches : bodyLayers.getValue().values()) for (Patch patch : patches) {
                            List<Sample> band = DisintegrationGeometry.clip(patch.vertices(), edge, true);
                            band = DisintegrationGeometry.clip(band, edge + 0.045, false);
                            emitGlow(glow, pose.last(), band);
                        }
                    }
                } finally { pose.popPose(); }
            }
        }
    }

    private static void emitSurface(VertexConsumer out, PoseStack.Pose pose, List<Sample> polygon, boolean quad) {
        for (int i = 1; i + 1 < polygon.size(); i++) {
            emit(out, pose, polygon.getFirst().vertex());
            emit(out, pose, polygon.get(i).vertex());
            emit(out, pose, polygon.get(i + 1).vertex());
            if (quad) emit(out, pose, polygon.get(i + 1).vertex());
        }
    }
    private static void emit(VertexConsumer out, PoseStack.Pose pose, Vertex v) {
        Vec3 p = v.position(), n = v.normal();
        out.addVertex(pose, (float)p.x, (float)p.y, (float)p.z).setColor(v.color()).setUv(v.u(), v.v())
                .setOverlay(v.overlay()).setLight(v.light()).setNormal(pose, (float)n.x, (float)n.y, (float)n.z);
    }
    private static void emitGlow(VertexConsumer out, PoseStack.Pose pose, List<Sample> band) {
        for (int i = 1; i + 1 < band.size(); i++) {
            glow(out, pose, band.getFirst().vertex()); glow(out, pose, band.get(i).vertex());
            glow(out, pose, band.get(i + 1).vertex()); glow(out, pose, band.get(i + 1).vertex());
        }
    }
    private static void glow(VertexConsumer out, PoseStack.Pose pose, Vertex v) {
        Vec3 p = v.position().add(v.normal().scale(0.002));
        out.addVertex(pose, (float)p.x, (float)p.y, (float)p.z).setColor(255, 181, 78, 210);
    }

    private static void remove(Effect effect) {
        if (EFFECTS.remove(effect.source.getId(), effect)) storedVertices -= effect.vertices;
    }
    private static void setLevel(ClientLevel current) {
        if (level != current) { clearWorld(); level = current; }
    }

    /**
     * Refresh only the material routing. Native RenderType shader states use GameRenderer suppliers and
     * texture states resolve ResourceLocation through TextureManager at draw time, so these handles
     * automatically use the replacement resources after reload. Never cache ShaderInstance/GL textures
     * or recapture the dying source here: retain its original pose, simulation and transaction identity.
     */
    public static void reloadMaterials() {
        for (Effect effect : EFFECTS.values()) {
            if (effect.rig != null && effect.patches != null) effect.layers = materialLayers(effect.rig, effect.patches);
        }
        // In particular, vertex-free dragon tombstones outlive the geometry and own no render resources.
    }

    private static Map<Integer, Map<RenderType, List<Patch>>> materialLayers(DisintegrationRig rig, List<Patch> patches) {
        Map<Integer, Map<RenderType, List<Patch>>> groups = new LinkedHashMap<>();
        for (Patch patch : patches) {
            int body = patch.part() < 0 ? rig.closestBody(patch.center()) : rig.bodyFor(patch.part());
            groups.computeIfAbsent(body, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(patch.material(), ignored -> new ArrayList<>()).add(patch);
        }
        return groups;
    }

    public static void clearWorld() {
        EFFECTS.clear(); TOMBSTONES.clear(); storedVertices = 0; highestPrepareSequence = 0; level = null;
    }
    @SubscribeEvent
    public static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) { clearWorld(); }
    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) { if (event.getLevel() == level) clearWorld(); }

    /** Native QA can observe these facts without adding QA dependencies or launch behavior to the release mod. */
    public static List<Diagnostic> diagnostics() {
        setLevel(Minecraft.getInstance().level);
        List<Diagnostic> result = new ArrayList<>();
        for (Effect e : EFFECTS.values()) {
            result.add(new Diagnostic(e.source.getUUID().toString(), e.transaction.identity().sequence(), e.age,
                    e.transaction.state().name(), e.vertices, e.rig == null ? List.of()
                    : e.rig.bodies().stream().map(DisintegrationRig.Body::name).toList(),
                    e.rig == null ? 0 : e.rig.joints().size(), e.rig != null && e.rig.degraded(), hides(e.source)));
        }
        return List.copyOf(result);
    }
    public static int tombstoneCount() { return TOMBSTONES.size(); }
    public record Diagnostic(String uuid, long sequence, long age, String stage, int vertices, List<String> bodies,
                             int joints, boolean degraded, boolean hidden) {}

    private static final class Effect {
        final LivingEntity source;
        final DisintegrationTransaction transaction;
        long age;
        int simulated, vertices;
        double lastThreshold;
        DisintegrationRig rig;
        List<Patch> patches;
        Map<Integer, Map<RenderType, List<Patch>>> layers;
        Effect(LivingEntity source, DisintegrationTransaction transaction) { this.source = source; this.transaction = transaction; }
    }
    private static final class Tombstone {
        final LivingEntity source;
        final DisintegrationTransaction transaction;
        boolean observedDeath;
        Tombstone(LivingEntity source, DisintegrationTransaction transaction, boolean observedDeath) {
            this.source = source; this.transaction = transaction; this.observedDeath = observedDeath;
        }
    }
}
