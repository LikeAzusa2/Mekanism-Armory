package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import dev.likeazusa2.mekanismarmory.client.gun.fx.RifleParticles;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.fx.RifleParticles.Kind;
import dev.likeazusa2.mekanismarmory.common.network.GunCorrosionPayload;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * A live surface pass, not a second entity render or a frozen corpse mesh. The dispatcher delegates the original draw
 * through Capture; position, UV, normal, alpha and light come from that very same posed skin/armor vertex stream.
 * Nothing is retained past that render call. This includes the dragon renderer's separately posed native body parts.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class RifleCorrosionRenderer {
    private static final int MAX_TARGETS = 128, MAX_VERTICES = 32_768, MAX_PATCHES = 512, MAX_COATING_TYPES = 256;
    private static final ResourceLocation DRAGON = ResourceLocation.withDefaultNamespace("textures/entity/enderdragon/dragon.png");
    private static final Map<RenderType, RenderType> COATINGS = new LinkedHashMap<>();
    private static final Map<UUID, State> STATES = new LinkedHashMap<>();
    private static ClientLevel world;
    private static boolean worldEntityPass;
    private static ShaderInstance surfaceShader;

    private RifleCorrosionRenderer() { }

    private static RenderType coating(RenderType source) {
        RenderType cached = COATINGS.get(source);
        if (cached != null) return cached;
        // Source identity includes the actual skin/armor/atlas texture; never infer it from a type's debug string.
        RenderStateShard.EmptyTextureStateShard texture = new RenderStateShard.EmptyTextureStateShard(() -> {
            source.setupRenderState();
            // In the pinned renderer TextureStateShard.clear is a no-op: Sampler0 remains bound. Balance the
            // rest immediately so armor's VIEW_OFFSET_Z matrix, output target and other source state cannot
            // leak into this pass. In particular, default NO_LAYERING / MAIN_TARGET do not reset these.
            source.clearRenderState();
        }, () -> { });
        RenderType result = RenderType.create("mekanismarmory_acid_surface", DefaultVertexFormat.NEW_ENTITY,
              VertexFormat.Mode.QUADS, 8192, false, true, RenderType.CompositeState.builder()
                    // CompositeState.states is texture, shader, transparency, depth, cull, lightmap, overlay,
                    // layering, output, texturing, write mask, color logic, line (verified in 1.21.1 sources).
                    .setTextureState(texture).setShaderState(new RenderStateShard.ShaderStateShard(() -> surfaceShader))
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST).setCullState(RenderStateShard.NO_CULL)
                    .setLightmapState(RenderStateShard.LIGHTMAP).setOverlayState(RenderStateShard.OVERLAY)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));
        if (COATINGS.size() >= MAX_COATING_TYPES) COATINGS.remove(COATINGS.keySet().iterator().next());
        COATINGS.put(source, result);
        return result;
    }

    @EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class ReloadCleanup {
        private ReloadCleanup() { }
        @SubscribeEvent
        public static void registerShaders(RegisterShadersEvent event) throws java.io.IOException {
            COATINGS.clear();
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                  ResourceLocation.fromNamespaceAndPath(MekanismArmory.MOD_ID, "rifle_acid_surface"),
                  DefaultVertexFormat.NEW_ENTITY), loaded -> surfaceShader = loaded);
        }
        @SubscribeEvent
        public static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
            // Runs in the resource reload apply phase. State may keep burning; all posed geometry is captured
            // anew each entity render, and shader suppliers resolve the reloaded native shader at draw time.
            event.registerReloadListener((ResourceManagerReloadListener) resources -> COATINGS.clear());
        }
    }

    @SubscribeEvent
    public static void worldStage(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) worldEntityPass = true;
        else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES
              || event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) worldEntityPass = false;
    }

    private static final class State {
        final int id, armor, burn;
        final long expires;
        long lastParticles = Long.MIN_VALUE;
        Vec3 lastPosition = Vec3.ZERO;
        State(GunCorrosionPayload p, long now) {
            id = p.targetId(); armor = p.armorReduction(); burn = p.burnDps(); expires = now + p.remainingTicks();
        }
    }

    public static void onState(GunCorrosionPayload payload) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        GunClientState.ensureWorld(level);
        syncWorld(level);
        State previous = STATES.get(payload.targetUuid());
        if (payload.remainingTicks() == 0 || payload.armorReduction() == 0 && payload.burnDps() == 0) {
            State removed = STATES.remove(payload.targetUuid());
            if (removed != null) GunSounds.burnLoop(level, payload.targetUuid(), removed.lastPosition, false);
            return;
        }
        if (STATES.size() >= MAX_TARGETS && previous == null) {
            UUID oldest = STATES.keySet().iterator().next();
            State removed = STATES.remove(oldest);
            GunSounds.burnLoop(level, oldest, removed.lastPosition, false);
        }
        State state = new State(payload, level.getGameTime());
        if (previous != null) { state.lastParticles = previous.lastParticles; state.lastPosition = previous.lastPosition; }
        STATES.put(payload.targetUuid(), state);
    }

    public static void tick(ClientLevel level) {
        syncWorld(level);
        STATES.entrySet().removeIf(entry -> {
            State state = entry.getValue();
            Entity target = level.getEntity(state.id);
            boolean valid = target != null && target.getUUID().equals(entry.getKey()) && !target.isRemoved()
                  && level.getGameTime() < state.expires;
            if (valid) state.lastPosition = target.position().add(0, target.getBbHeight() * .5, 0);
            GunSounds.burnLoop(level, entry.getKey(), state.lastPosition, valid && state.burn > 0);
            return !valid;
        });
    }

    /** Null means the original renderer should receive its buffer unchanged. No renderer or pose is invoked twice. */
    public static Capture begin(Entity entity, MultiBufferSource original) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || entity.level() != level || !worldEntityPass) return null;
        syncWorld(level);
        Entity owner = entity instanceof EnderDragonPart part ? part.parentMob : entity;
        if (!(owner instanceof LivingEntity)) return null;
        State state = STATES.get(owner.getUUID());
        if (state == null || state.id != owner.getId() || level.getGameTime() >= state.expires) return null;
        return new Capture(original, owner, state);
    }

    public static final class Capture implements MultiBufferSource {
        private final MultiBufferSource original;
        private final Entity target;
        private final State state;
        private final Map<RenderType, Consumer> layers = new IdentityHashMap<>();
        private final List<Face> faces = new ArrayList<>();
        private int vertexCount;

        private Capture(MultiBufferSource original, Entity target, State state) {
            this.original = original; this.target = target; this.state = state;
        }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            VertexConsumer actual = original.getBuffer(type);
            if (!captureLayer(type, target instanceof EnderDragon) || vertexCount >= MAX_VERTICES) return actual;
            Consumer capture = layers.computeIfAbsent(type, key -> new Consumer(key));
            // Native BufferSource may replace a buffer after flushing it, even for a previously seen type.
            capture.delegate = actual;
            return capture;
        }

        /** Called immediately after the original renderer returns, before its dispatcher pops the pose. */
        public void finish() {
            for (Consumer consumer : layers.values()) consumer.finishVertex();
            if (faces.isEmpty()) return;
            Map<RenderType, List<Face>> surfaces = new LinkedHashMap<>();
            for (Face face : faces) surfaces.computeIfAbsent(face.source(), key -> new ArrayList<>()).add(face);
            long tick = world.getGameTime();
            double time = tick + Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            float fade = (float) Mth.clamp((state.expires - time) / 10, 0, 1);
            long seed = target.getUUID().getLeastSignificantBits();
            int patches = 0;
            Vertex particle = null;
            for (Map.Entry<RenderType, List<Face>> surface : surfaces.entrySet()) {
                VertexConsumer overlay = original.getBuffer(coating(surface.getKey()));
                for (Face face : surface.getValue()) {
                    int faceIndex = face.index();
                    Vertex first = face.vertices()[0];
                    // UV and face index remain stable as limbs, armor and dragon segments animate.
                    double hash = noise(seed + faceIndex * 137L, first.u() * 17 + first.v() * 31);
                    if (hash < .22 || patches >= MAX_PATCHES) continue;
                    double u = .24 + noise(seed + faceIndex * 71L, first.u() * 9) * .38;
                    double v = .24 + noise(seed + faceIndex * 43L, first.v() * 9) * .28;
                    if (face.vertices().length == 3 && u + v > .78) v = .78 - u;
                    double radius = .21 + hash * .09;
                    Vertex centre = interpolate(face, u, v);
                    if (centre.alpha() < .1 || centre.normal().lengthSqr() < .25) continue;
                    float wet = fade * (.45F + Math.min(state.armor, 6) * .02F);
                    float scorch = fade * (.25F + state.burn * .045F);
                    patch(overlay, face, u, v, radius * 1.18, 0x30341D, scorch, .0016);
                    patch(overlay, face, u, v, radius, 0x9BB943, wet, .0028);
                    // A narrow highlight on the same surface makes the coating read as wet rather than a solid tint.
                    patch(overlay, face, u - radius * .22, v - radius * .25, radius * .34, 0xE1EEB5,
                          wet * .55F * (float) (.65 + .35 * Math.sin(time * .15 + hash * 20)), .0034);
                    patches++;
                    if (particle == null && noise(seed + tick * 17 + faceIndex, hash) > .78) particle = centre;
                }
            }
            // One small emission group per target per four ticks, sourced from this frame's actual mesh, never its box.
            if (particle != null && (state.lastParticles == Long.MIN_VALUE || tick - state.lastParticles >= 4)) {
                state.lastParticles = tick;
                // Pinned LevelRenderer.renderLevel creates an identity entity PoseStack (line 999); camera rotation
                // is applied separately to RenderSystem's model-view stack (994-997), not to captured CPU vertices.
                // renderEntity passes lerped entity minus camera (1248-1266), and the dispatcher adds renderOffset.
                // Thus these already-posed vertices/normals are in camera-relative WORLD axes: only add camera here.
                Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
                Vec3 position = particle.position().add(camera).add(particle.normal().scale(.008));
                RifleParticles.emit(world, Kind.ACID_DROP, position, new Vec3(0, -.025, 0), 0xB4D363, .42F);
                if (state.burn > 0) {
                    RifleParticles.emit(world, Kind.ACID_BUBBLE, position, particle.normal().scale(.018).add(0, .01, 0), 0xD4E991, .35F);
                    if ((tick & 7) == 0) RifleParticles.emit(world, Kind.ACID_MIST, position, new Vec3(0, .025, 0), 0xC9DC96, .6F);
                }
            }
            faces.clear(); layers.clear();
        }

        private final class Consumer implements VertexConsumer {
            private VertexConsumer delegate;
            private final RenderType source;
            private final int size;
            private final List<Vertex> face;
            private boolean pending;
            private float x, y, z, u, v, nx, ny, nz, alpha = 1;
            private int light;
            Consumer(RenderType source) {
                this.source = source; size = source.mode() == VertexFormat.Mode.QUADS ? 4 : 3;
                face = new ArrayList<>(size);
            }
            @Override public VertexConsumer addVertex(float x, float y, float z) {
                finishVertex();
                delegate.addVertex(x, y, z);
                this.x = x; this.y = y; this.z = z; u = v = nx = ny = nz = 0; alpha = 1; light = 0;
                pending = ++vertexCount <= MAX_VERTICES && Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z);
                return this;
            }
            private void finishVertex() {
                if (!pending) return;
                pending = false;
                face.add(new Vertex(new Vec3(x, y, z), u, v, new Vec3(nx, ny, nz).normalize(), alpha, light));
                if (face.size() == size) {
                    faces.add(new Face(source, face.toArray(Vertex[]::new), faces.size())); face.clear();
                }
            }
            @Override public VertexConsumer setColor(int r, int g, int b, int a) { delegate.setColor(r, g, b, a); alpha = a / 255F; return this; }
            @Override public VertexConsumer setUv(float u, float v) { delegate.setUv(u, v); this.u = u; this.v = v; return this; }
            @Override public VertexConsumer setUv1(int u, int v) { delegate.setUv1(u, v); return this; }
            @Override public VertexConsumer setUv2(int u, int v) { delegate.setUv2(u, v); light = u & 65535 | (v & 65535) << 16; return this; }
            @Override public VertexConsumer setNormal(float x, float y, float z) { delegate.setNormal(x, y, z); nx = x; ny = y; nz = z; return this; }
            @Override public VertexConsumer misc(VertexFormatElement element, int... data) { delegate.misc(element, data); return this; }
        }
    }

    private record Vertex(Vec3 position, float u, float v, Vec3 normal, float alpha, int light) { }
    private record Face(RenderType source, Vertex[] vertices, int index) { }

    private static boolean captureLayer(RenderType type, boolean dragon) {
        if (type.format() != DefaultVertexFormat.NEW_ENTITY && type.format() != DefaultVertexFormat.BLOCK) return false;
        if (type.mode() != VertexFormat.Mode.QUADS && type.mode() != VertexFormat.Mode.TRIANGLES) return false;
        if (dragon) return type == RenderType.entityCutoutNoCull(DRAGON) || type == RenderType.entityDecal(DRAGON);
        String name = type.name.toLowerCase(Locale.ROOT);
        // The formats alone also admit eyes and emissive copies. Such repeated effects are not physical wet surfaces.
        return !name.contains("glint") && !name.contains("eyes") && !name.contains("emissive")
              && !name.contains("energy_swirl") && !name.contains("text") && !name.contains("beam")
              && !name.contains("outline") && !name.contains("lightning") && !name.contains("explosion");
    }

    private static Vertex interpolate(Face face, double u, double v) {
        Vertex[] vertices = face.vertices();
        double[] weights = vertices.length == 3 ? new double[]{1 - u - v, u, v}
              : new double[]{(1 - u) * (1 - v), u * (1 - v), u * v, (1 - u) * v};
        Vec3 p = Vec3.ZERO, n = Vec3.ZERO;
        double uvU = 0, uvV = 0, alpha = 0;
        for (int i = 0; i < vertices.length; i++) {
            Vertex vertex = vertices[i]; double w = weights[i];
            p = p.add(vertex.position().scale(w)); n = n.add(vertex.normal().scale(w));
            uvU += vertex.u() * w; uvV += vertex.v() * w; alpha += vertex.alpha() * w;
        }
        return new Vertex(p, (float) uvU, (float) uvV, n.normalize(), (float) alpha, vertices[0].light());
    }

    private static void patch(VertexConsumer out, Face face, double u, double v, double radius, int rgb, float alpha, double offset) {
        Vertex centre = interpolate(face, u, v);
        for (int i = 0; i < 10; i++) {
            double a = i * Math.PI / 5, b = (i + 1) * Math.PI / 5;
            double edgeA = radius * (.9 + .1 * Math.sin(i * 2.3 + centre.u() * 31));
            double edgeB = radius * (.9 + .1 * Math.sin((i + 1) * 2.3 + centre.u() * 31));
            Vertex first = interpolateClamped(face, u + Math.cos(a) * edgeA, v + Math.sin(a) * edgeA * .7);
            Vertex second = interpolateClamped(face, u + Math.cos(b) * edgeB, v + Math.sin(b) * edgeB * .7);
            surfaceVertex(out, centre, rgb, alpha * centre.alpha(), offset);
            surfaceVertex(out, first, rgb, 0, offset);
            surfaceVertex(out, second, rgb, 0, offset);
            surfaceVertex(out, second, rgb, 0, offset);
        }
    }
    private static Vertex interpolateClamped(Face face, double u, double v) {
        u = Mth.clamp(u, .001, .999); v = Mth.clamp(v, .001, .999);
        if (face.vertices().length == 3 && u + v > .999) { double sum = u + v; u *= .999 / sum; v *= .999 / sum; }
        return interpolate(face, u, v);
    }
    private static void surfaceVertex(VertexConsumer out, Vertex vertex, int rgb, float alpha, double offset) {
        Vec3 n = vertex.normal(), p = vertex.position().add(n.scale(offset));
        out.addVertex((float) p.x, (float) p.y, (float) p.z).setColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255,
              (int) (Mth.clamp(alpha, 0, 1) * 255)).setUv(vertex.u(), vertex.v())
              .setOverlay(OverlayTexture.NO_OVERLAY).setLight(vertex.light()).setNormal((float) n.x, (float) n.y, (float) n.z);
        // The surface shader samples source alpha only: holes remain empty, while black skins and armor
        // cannot multiply the independent liquid color into invisibility. Normal light and fog still apply.
    }
    private static double noise(long seed, double value) {
        double n = Math.sin((seed & 0xFFFFF) * .0017 + value * 12.9898) * 43758.5453;
        return n - Math.floor(n);
    }
    private static void syncWorld(ClientLevel level) { if (world != level) { clear(); world = level; } }
    public static void clear() {
        if (world != null) STATES.forEach((uuid, state) -> GunSounds.burnLoop(world, uuid, state.lastPosition, false));
        STATES.clear(); COATINGS.clear(); world = null; worldEntityPass = false;
    }
}
