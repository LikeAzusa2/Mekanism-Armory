package dev.likeazusa2.mekanismarmory.client.quantum;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * World side of the Quantum Judgment slash: one short, bright, depth tested world slit that opens
 * along the frozen release swipe and fades over <strong>one tick</strong> after the actual outward
 * endpoint of the blade.
 *
 * <p>Reference parity (T2), all of it expressed in Armory's own cyan/violet palette:</p>
 * <ul>
 *   <li>only the <strong>caster</strong> ever sees the world slit, and in their own first or third
 *       person view; the player animation and the target cuts stay shared;</li>
 *   <li>the slit lies on the fixed world plane {@code releaseEye + look * 1.4} with a default full
 *       length of 2.3 blocks; the first-person slit is calibrated <em>once</em> from the projected
 *       start and end of the blade's own outward path and never follows the camera, head or the
 *       hand recovery again;</li>
 *   <li>three layers with full widths {@code .012 / .075 / .18} blocks and peak alphas
 *       {@code .90 / .50 / .20}; the half-width constants are exactly half of those;</li>
 *   <li>six deterministic short flecks per action, length {@code .04..12}, full width
 *       {@code .002..004}, at most {@code .75} tick of life, derived from the release clock so a
 *       skipped frame can never re-randomise or restart them;</li>
 *   <li>the completion age is solved from the projected advance of the drawn blade, and every layer
 *       fades together for {@code 1} tick after it: no hold, no close, no shrink, no reverse
 *       light;</li>
 *   <li>ends taper at most {@code .12} blocks and the advancing front is enhanced by at most
 *       {@code 1.2};</li>
 *   <li>vertex format {@code POSITION_TEX_COLOR} (Position / UV0 / Color), {@code QUADS}, dedicated
 *       reused buffer, one flush per frame inside {@code AFTER_PARTICLES}, additive
 *       {@code LIGHTNING_TRANSPARENCY}, {@code LEQUAL_DEPTH_TEST}, colour write only, no cull,
 *       shader fog; the no-shader path uses only {@code POSITION_COLOR} geometry with the same
 *       silhouette, tint, alpha and clock.</li>
 * </ul>
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class QuantumRiftRenderer {
    private static final ResourceLocation SHADER = ResourceLocation.fromNamespaceAndPath(MekanismArmory.MOD_ID, "quantum_rift");

    /** Full length of the fixed world slit before the projected calibration: 2.3 blocks. */
    static final float HALF_LENGTH = 1.15F;
    /** Full widths are .012 / .075 / .18; these are exactly their halves, never divided again. */
    static final float CORE_HALF_WIDTH = .006F;
    static final float BODY_HALF_WIDTH = .0375F;
    static final float GLOW_HALF_WIDTH = .09F;
    /** Peak alphas of the three layers. */
    private static final float CORE_ALPHA = .90F;
    private static final float BODY_ALPHA = .50F;
    private static final float GLOW_ALPHA = .20F;
    /** Armory palette: near-white cyan core, violet body, cyan glow. */
    static final int CORE_RGB = 0xE6FBFF;
    static final int BODY_RGB = 0x8A6BFF;
    static final int GLOW_RGB = 0x4FD2FF;

    /** Everything fades over exactly one tick after the actual outward endpoint. */
    static final float FADE_TICKS = 1F;
    /** Deterministic short flecks of one action. */
    static final int FLECK_COUNT = 6;
    static final float FLECK_TICKS = .75F;
    /** Longest taper at either end, in blocks along the slit. */
    private static final float MAX_TAPER = .12F;
    /** Length of the enhanced advancing front, in blocks. */
    private static final float HEAD_LENGTH = .12F;
    /** Distance from the release eye to the fixed release plane. */
    private static final double PLANE_DEPTH = 1.4;
    /** Age at which an uncalibrated first-person slit falls back to the fixed aim base. */
    private static final float CALIBRATION_FALLBACK_TICKS = 3F;
    /** Below this projected depth the projected advance falls back to the plain sweep. */
    private static final float MIN_PROJECTED_DEPTH = .05F;
    /** Safety bound of the rift list; a real rift is gone long before this. */
    private static final float MAX_LIFETIME = 16F;
    private static final int MAX_RIFTS = 4;
    private static final int SOFT_BANDS = 12;

    /** Draw broad light first, then the blade-coloured body and the near-white core. */
    private static final Layer[] LAYERS = {
            new Layer(GLOW_HALF_WIDTH, GLOW_ALPHA, GLOW_RGB),
            new Layer(BODY_HALF_WIDTH, BODY_ALPHA, BODY_RGB),
            new Layer(CORE_HALF_WIDTH, CORE_ALPHA, CORE_RGB)
    };

    private static ShaderInstance shader;
    private static boolean shaderFailed;
    private static final List<Rift> RIFTS = new ArrayList<>();
    private static final ByteBufferBuilder BUFFER = new ByteBufferBuilder(8192);

    private static final RenderType RIFT = RenderType.create("mekanismarmory_quantum_rift",
            DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 1536, false, true,
            RenderType.CompositeState.builder()
                    .setShaderState(new RenderStateShard.ShaderStateShard(QuantumRiftRenderer::currentShader))
                    .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));

    private static final RenderType FALLBACK = RenderType.create("mekanismarmory_quantum_rift_fallback",
            DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 1536, false, true,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));

    private QuantumRiftRenderer() {
    }

    private record Layer(float halfWidth, float alpha, int rgb) {
    }

    /**
     * One transverse strip of one layer between two points along the slit. {@code u0}/{@code u1} are
     * the normalised positions along the whole slit, {@code w0}/{@code w1} the half widths at the
     * ends and {@code alpha0}/{@code alpha1} the already tapered and front-enhanced opacities.
     */
    private record Profile(Vec3 across, Vec3 a, Vec3 b, float w0, float w1, float u0, float u1, int rgb,
                           float alpha0, float alpha1) {
    }

    /** Straight slit frame in world space. */
    private record Slit(Vec3 start, Vec3 axis, Vec3 across, float halfLength, float w0, float w1,
                        float startU, float endU) {
        Slit(Vec3 start, Vec3 axis, Vec3 across, float halfLength) {
            this(start, axis, across, halfLength, 1F, 1F, 0F, 1F);
        }

        boolean finite() {
            return QuantumRiftRenderer.finite(start) && QuantumRiftRenderer.finite(axis)
                    && QuantumRiftRenderer.finite(across) && Float.isFinite(halfLength)
                    && Float.isFinite(w0) && Float.isFinite(w1)
                    && Float.isFinite(startU) && Float.isFinite(endU);
        }
    }

    private static final class Rift {
        private final UUID player;
        private final int sequence;
        private final double releaseTick;
        /** Fixed at the release: first person calibrates on the drawn blade, else the aim base. */
        private final boolean firstPerson;
        /** Fixed world release plane: 1.4 blocks in front of the release eye. */
        private final Vec3 planeCenter;
        /** Release look, the plane normal of every unprojection. */
        private final Vec3 look;
        /** The fixed aim basis; used as is for third person and as the calibration fallback. */
        private final Slit base;
        /** The drawn slit; {@code null} only while the one-shot first-person calibration waits. */
        private Slit slit;
        private float completionAge;
        private final float[] fleckAges = new float[FLECK_COUNT];
        /** Inverse of this frame's world clip and its camera, cached while the calibration waits. */
        private Matrix4f inverse;
        private Vec3 camera;

        private Rift(UUID player, int sequence, double releaseTick, boolean firstPerson, Vec3 planeCenter,
                     Vec3 look, Slit base) {
            this.player = player;
            this.sequence = sequence;
            this.releaseTick = releaseTick;
            this.firstPerson = firstPerson;
            this.planeCenter = planeCenter;
            this.look = look;
            this.base = base;
        }
    }

    // ------------------------------------------------------------------ registration

    /**
     * Registers the dedicated rift shader. NeoForge fires this again for every shader reload, so the
     * load callback always replaces the instance with the freshly compiled one.
     */
    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) {
        shader = null;
        try {
            ShaderInstance instance = new ShaderInstance(event.getResourceProvider(), SHADER,
                    DefaultVertexFormat.POSITION_TEX_COLOR);
            event.registerShader(instance, loaded -> {
                shader = loaded;
                shaderFailed = false;
            });
        } catch (Exception exception) {
            // A broken shader must never take the client down; the colour-only path is used instead.
            shader = null;
            shaderFailed = true;
        }
    }

    /**
     * A client resource reload (F3+T, pack change, language change) drops pose, rift, charge hum and
     * the mesh owner's world state, so no visual can survive a reload with stale state.
     */
    @SubscribeEvent
    public static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> QuantumSlashRenderer.onResourceReload());
    }

    private static ShaderInstance currentShader() {
        return shader;
    }

    // ------------------------------------------------------------------ lifecycle

    /** True while the local first-person slit of this action still waits for its hand frame. */
    static boolean awaitingCalibration(int sequence) {
        for (Rift rift : RIFTS) {
            if (rift.sequence == sequence && rift.firstPerson && rift.slit == null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Freezes the world slit of one accepted release. Only the caster ever reaches this: the caller
     * checks the local player identity, so no network broadcast suppression is involved.
     *
     * @param player      exact caster identity
     * @param sequence    action sequence
     * @param eye         caster eye position at the release
     * @param aim         frozen release aim
     * @param releaseTick authoritative release tick, the only clock the slit uses
     * @param firstPerson whether the caster was in first person at the release
     */
    static void onRelease(UUID player, int sequence, Vec3 eye, QuantumSwordPose.Aim aim, long releaseTick,
                          boolean firstPerson) {
        if (player == null || !aim.finite() || !finite(eye)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !minecraft.player.getUUID().equals(player)) {
            // Caster only: the slit is never created for another player's action.
            return;
        }
        if (minecraft.level == null) {
            return;
        }
        RIFTS.removeIf(rift -> rift.player.equals(player) && rift.sequence >= sequence);
        if (RIFTS.size() >= MAX_RIFTS) {
            RIFTS.remove(0);
        }
        Vec3 look = aim.forward().normalize();
        if (look.lengthSqr() < 1.0E-8) {
            return;
        }
        Vec3 centre = eye.add(look.scale(PLANE_DEPTH));
        // Keep the projected first-person plane intact. In third person the hands sweep below eye level.
        Slit base = basis(firstPerson ? centre : centre.subtract(aim.up().scale(.35)), aim, look);
        Rift rift = new Rift(player, sequence, releaseTick, firstPerson, centre, look, base);
        if (!firstPerson) {
            settle(rift, base);
        }
        RIFTS.add(rift);
    }

    /**
     * The fixed aim basis: the slit spans the swipe and {@code swipe x look}, i.e. it lies in the
     * release plane and faces the release direction.
     */
    private static Slit basis(Vec3 centre, QuantumSwordPose.Aim aim, Vec3 look) {
        Vec3 axis = aim.swipe().subtract(look.scale(aim.swipe().dot(look)));
        if (axis.lengthSqr() < 1.0E-8) {
            axis = look.cross(new Vec3(0, 1, 0));
        }
        if (axis.lengthSqr() < 1.0E-8) {
            axis = look.cross(new Vec3(1, 0, 0));
        }
        axis = axis.normalize();
        Vec3 across = axis.cross(look);
        if (across.lengthSqr() < 1.0E-8) {
            across = look.cross(new Vec3(0, 1, 0));
        }
        across = across.lengthSqr() < 1.0E-8 ? new Vec3(0, 1, 0) : across.normalize();
        Vec3 start = centre.subtract(axis.scale(HALF_LENGTH));
        return new Slit(start, axis, across, HALF_LENGTH);
    }

    /** Drops the slit of exactly this action; a late cancel never removes a newer one. */
    static void onCancel(UUID player, int sequence) {
        RIFTS.removeIf(rift -> rift.player.equals(player) && rift.sequence == sequence);
    }

    /** Drops everything; used for level change, disconnect and resource reload. */
    public static void clearWorld() {
        RIFTS.clear();
        BUFFER.clear();
    }

    // ------------------------------------------------------------------ one-shot calibration

    /**
     * Places the first-person slit on the world call of the drawn blade. Called from the first valid
     * hand frame after the release with the hand clip of that frame and the two blade-edge points the
     * outward draw starts and ends at. Each point is projected to its NDC and turned into a line of
     * sight through the cached world inverse and intersected with the fixed release plane, so the
     * slit lies on the path the drawn edge travels and never follows the camera afterwards.
     */
    static void calibrateFirstPerson(int sequence, Matrix4f clip, Vec3 from, Vec3 to) {
        Rift rift = null;
        for (Rift candidate : RIFTS) {
            if (candidate.sequence == sequence && candidate.firstPerson && candidate.slit == null) {
                rift = candidate;
                break;
            }
        }
        if (rift == null || rift.inverse == null || rift.camera == null) {
            return;
        }
        Slit projected = project(rift, clip, from, to);
        if (projected == null) {
            // Keep waiting; the render path falls back to the aim base after three ticks.
            return;
        }
        settle(rift, projected);
        rift.inverse = null;
        rift.camera = null;
    }

    private static Slit project(Rift rift, Matrix4f clip, Vec3 from, Vec3 to) {
        if (clip == null || !finite(from) || !finite(to)) {
            return null;
        }
        Vector4f p0 = clip.transform(new Vector4f((float) from.x, (float) from.y, (float) from.z, 1F));
        Vector4f p1 = clip.transform(new Vector4f((float) to.x, (float) to.y, (float) to.z, 1F));
        if (!finite(p0) || !finite(p1) || p0.w <= MIN_PROJECTED_DEPTH || p1.w <= MIN_PROJECTED_DEPTH) {
            return null;
        }
        double distance = rift.planeCenter.subtract(rift.camera).dot(rift.look);
        if (!(distance > 1.0E-3)) {
            return null;
        }
        Vec3 a = planeHit(rift, p0.x / p0.w, p0.y / p0.w, distance);
        Vec3 b = planeHit(rift, p1.x / p1.w, p1.y / p1.w, distance);
        if (a == null || b == null) {
            return null;
        }
        Vec3 delta = b.subtract(a);
        double span = delta.length();
        if (!Double.isFinite(span) || span < 1.0E-3) {
            return null;
        }
        Vec3 axis = delta.scale(1 / span);
        Vec3 across = axis.cross(rift.look);
        if (across.lengthSqr() < 1.0E-6) {
            return null;
        }
        Slit slit = new Slit(a, axis, across.normalize(), (float) (span * .5), p0.w, p1.w, 0F, 1F);
        return slit.finite() ? slit : null;
    }

    /** Where the line of sight through a near-plane NDC point crosses the fixed release plane. */
    private static Vec3 planeHit(Rift rift, float x, float y, double distance) {
        Vec3 ray = unproject(rift.inverse, x, y);
        if (ray == null) {
            return null;
        }
        double along = ray.dot(rift.look);
        if (!(along > 1.0E-4)) {
            return null;
        }
        double scale = distance / along;
        if (!Double.isFinite(scale) || scale > PLANE_DEPTH * 3) {
            return null;
        }
        Vec3 hit = rift.camera.add(ray.scale(scale));
        return finite(hit) ? hit : null;
    }

    private static Vec3 unproject(Matrix4f inverse, float x, float y) {
        Vec3 near = unprojectPoint(inverse, x, y, -1F);
        Vec3 far = unprojectPoint(inverse, x, y, 1F);
        if (near == null || far == null) {
            return null;
        }
        Vec3 ray = far.subtract(near);
        return finite(ray) && ray.lengthSqr() > 1.0E-9 ? ray.normalize() : null;
    }

    private static Vec3 unprojectPoint(Matrix4f inverse, float x, float y, float z) {
        Vector4f point = new Vector4f(x, y, z, 1F).mul(inverse);
        if (!finite(point) || Math.abs(point.w) < 1.0E-6F) {
            return null;
        }
        return new Vec3(point.x / point.w, point.y / point.w, point.z / point.w);
    }

    /**
     * Solve the outward-draw completion once, from the release clock rather than the first frame that
     * observes the end, so skipped frames cannot prolong the slit.
     */
    private static void settle(Rift rift, Slit slit) {
        rift.slit = slit;
        rift.completionAge = ageAt(rift, slit, 1F);
        for (int i = 0; i < FLECK_COUNT; i++) {
            rift.fleckAges[i] = ageAt(rift, slit, (i + 1F) / (FLECK_COUNT + 1F));
        }
    }

    private static float ageAt(Rift rift, Slit slit, float progress) {
        float low = 0F;
        float high = sweepEnd(rift);
        for (int i = 0; i < 20; i++) {
            float middle = (low + high) * .5F;
            if (advance(slit, sweep(rift, middle)) >= progress) {
                high = middle;
            } else {
                low = middle;
            }
        }
        return high;
    }

    private static float sweepEnd(Rift rift) {
        return rift.firstPerson ? QuantumSwordPose.FIRST_PERSON_SLASH_TICKS : QuantumSwordPose.SLASH_TICKS;
    }

    private static float opacity(Rift rift, float age) {
        return rift.slit == null ? 0F : 1F - Mth.clamp((age - rift.completionAge) / FADE_TICKS, 0F, 1F);
    }

    /** The near-tip hint shares the world slit's endpoint and fade clock. */
    static float leadingEdgeOpacity(int sequence, float age) {
        for (Rift rift : RIFTS) {
            if (rift.sequence == sequence) {
                return opacity(rift, age);
            }
        }
        return 0F;
    }

    // ------------------------------------------------------------------ render

    /**
     * Renders every live slit. Called once per frame from the explicit world stage by
     * {@link QuantumSlashRenderer}; nothing is drawn in the inventory, GUI or entity preview pipeline.
     */
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            clearWorld();
            return;
        }
        if (RIFTS.isEmpty()) {
            return;
        }
        float partial = minecraft.getTimer().getGameTimeDeltaPartialTick(false);
        double now = level.getGameTime() + (double) partial;
        Matrix4f matrix = event.getPoseStack().last().pose();
        if (!matrix.isFinite()) {
            return;
        }
        Vec3 camera = event.getCamera().getPosition();

        // The one pending first-person slit may consume this frame's world clip inverse.
        for (Rift rift : RIFTS) {
            if (rift.slit == null && rift.firstPerson) {
                Matrix4f inverse = new Matrix4f(event.getProjectionMatrix())
                        .mul(RenderSystem.getModelViewMatrix()).mul(matrix).invert();
                if (inverse.isFinite()) {
                    rift.inverse = inverse;
                    rift.camera = camera;
                }
            }
        }

        List<Profile> profiles = new ArrayList<>();
        for (int i = RIFTS.size() - 1; i >= 0; i--) {
            Rift rift = RIFTS.get(i);
            Player owner = level.getPlayerByUUID(rift.player);
            float age = (float) (now - rift.releaseTick);
            if (owner == null || !Float.isFinite(age) || age > MAX_LIFETIME) {
                RIFTS.remove(i);
                continue;
            }
            if (age < 0F) {
                continue;
            }
            if (rift.slit == null) {
                // Never draw the aim placeholder into a visible frame: wait, then lock the base.
                if (age < CALIBRATION_FALLBACK_TICKS) {
                    continue;
                }
                settle(rift, rift.base);
                rift.inverse = null;
                rift.camera = null;
            }
            if (age >= rift.completionAge + FADE_TICKS) {
                RIFTS.remove(i);
                continue;
            }
            collect(profiles, rift, age);
        }
        if (profiles.isEmpty()) {
            return;
        }
        boolean useShader = shader != null && !shaderFailed;
        if (useShader) {
            drawShader(profiles, matrix, camera);
        } else {
            drawFallback(profiles, matrix, camera);
        }
    }

    /** 0..1 progress of the outward draw, from the shared sword sweep factors. */
    private static float sweep(Rift rift, float age) {
        return rift.firstPerson
                ? QuantumSwordPose.position(QuantumSwordPose.firstPersonSweep(age))
                : QuantumSwordPose.thirdPersonSweep(age);
    }

    /**
     * Normalised world advance. With endpoint depths {@code w0,w1} the projected advance is
     * {@code t*w1 / lerp(t, w0, w1)}: it starts at the first point, ends exactly on the second and
     * stays closest to the moving blade in between. The raw progress is remapped through the slice
     * of the projected span this slit covers.
     */
    private static float advance(Slit slit, float t) {
        float raw = t;
        if (slit.w0 != 1F || slit.w1 != 1F) {
            float depth = Mth.lerp(t, slit.w0, slit.w1);
            if (depth >= MIN_PROJECTED_DEPTH) {
                float projected = t * slit.w1 / depth;
                if (Float.isFinite(projected)) {
                    raw = Mth.clamp(projected, 0F, 1F);
                }
            }
        }
        float span = slit.endU - slit.startU;
        if (!Float.isFinite(span) || span <= 1.0E-4F) {
            return raw;
        }
        return Mth.clamp((raw - slit.startU) / span, 0F, 1F);
    }

    private static void collect(List<Profile> out, Rift rift, float age) {
        Slit slit = rift.slit;
        float fade = opacity(rift, age);
        if (slit == null || fade <= 0F) {
            return;
        }
        float length = slit.halfLength * 2F;
        float end = length * advance(slit, sweep(rift, age));
        if (end <= .001F) {
            return;
        }
        float taper = Math.min(MAX_TAPER, Math.min(end / 3F, length / 3F));
        for (Layer layer : LAYERS) {
            float peak = layer.halfWidth();
            span(out, slit, layer, 0F, taper, 0F, peak, length, end, fade);
            if (end - taper > taper) {
                span(out, slit, layer, taper, end - taper, peak, peak, length, end, fade);
            }
            span(out, slit, layer, end - taper, end, peak, 0F, length, end, fade);
        }
        flecks(out, rift, age, fade);
    }

    /** One layer strip, split at the enhanced front so the boost stays inside the leading .12. */
    private static void span(List<Profile> out, Slit slit, Layer layer, float a0, float a1, float w0, float w1,
                             float length, float end, float fade) {
        if (a1 <= a0) {
            return;
        }
        float headStart = Math.max(0F, end - HEAD_LENGTH);
        if (a0 < headStart && a1 > headStart) {
            float width = Mth.lerp((headStart - a0) / (a1 - a0), w0, w1);
            span(out, slit, layer, a0, headStart, w0, width, length, end, fade);
            span(out, slit, layer, headStart, a1, width, w1, length, end, fade);
            return;
        }
        // The advancing front is at most 1.2x and its alpha is clamped at one.
        float alpha0 = layer.alpha() * fade * (1F + .2F * Mth.clamp((a0 - headStart) / HEAD_LENGTH, 0F, 1F));
        float alpha1 = layer.alpha() * fade * (1F + .2F * Mth.clamp((a1 - headStart) / HEAD_LENGTH, 0F, 1F));
        out.add(new Profile(slit.across(), slit.start().add(slit.axis().scale(a0)),
                slit.start().add(slit.axis().scale(a1)), w0, w1, a0 / length, a1 / length, layer.rgb(),
                Mth.clamp(alpha0, 0F, 1F), Mth.clamp(alpha1, 0F, 1F)));
    }

    /** Six release-clock flecks, fixed to this action and never re-randomised per frame. */
    private static void flecks(List<Profile> out, Rift rift, float age, float fade) {
        Slit slit = rift.slit;
        float length = slit.halfLength * 2F;
        for (int i = 0; i < FLECK_COUNT; i++) {
            float elapsed = age - rift.fleckAges[i];
            if (elapsed < 0F || elapsed >= FLECK_TICKS) {
                continue;
            }
            float t = elapsed / FLECK_TICKS;
            float side = noise(rift.sequence, i, 0) < .5F ? -1F : 1F;
            float span = .04F + .08F * noise(rift.sequence, i, 1);
            float halfWidth = .001F + .001F * noise(rift.sequence, i, 2);
            float offset = side * (.018F + (.025F + .04F * noise(rift.sequence, i, 3)) * t);
            float along = length * (i + 1F) / (FLECK_COUNT + 1F) - .035F * t;
            Vec3 head = slit.start().add(slit.axis().scale(along)).add(slit.across().scale(offset));
            Vec3 tail = head.subtract(slit.axis().scale(span)).add(slit.across().scale(side * .012F));
            Vec3 middle = tail.lerp(head, .8);
            int rgb = mix(BODY_RGB, CORE_RGB, .3F + .4F * noise(rift.sequence, i, 4));
            float alpha = .85F * (1F - t) * fade;
            out.add(new Profile(slit.across(), tail, middle, 0F, halfWidth, 0F, .8F, rgb, 0F, alpha));
            out.add(new Profile(slit.across(), middle, head, halfWidth, 0F, .8F, 1F, rgb, alpha, 0F));
        }
    }

    /** Deterministic per-action noise in {@code 0..1}; the sequence replaces the reference charge id. */
    private static float noise(int sequence, int index, int salt) {
        int seed = sequence * 0x9E3779B9 ^ index * 0x85EBCA6B ^ salt * 0xC2B2AE35;
        seed = (seed ^ seed >>> 16) * 0x7FEB352D;
        seed = (seed ^ seed >>> 15) * 0x846CA68B;
        return ((seed ^ seed >>> 16) >>> 8) / 16777215F;
    }

    private static int mix(int from, int to, float amount) {
        float t = Mth.clamp(amount, 0F, 1F);
        int red = (int) Mth.lerp(t, from >> 16 & 255, to >> 16 & 255);
        int green = (int) Mth.lerp(t, from >> 8 & 255, to >> 8 & 255);
        int blue = (int) Mth.lerp(t, from & 255, to & 255);
        return red << 16 | green << 8 | blue;
    }

    // ------------------------------------------------------------------ vertex paths

    /** Shader path: Position / UV0 / Color quads, UV0 = (along, across 0..1), no sampler. */
    private static void drawShader(List<Profile> profiles, Matrix4f matrix, Vec3 camera) {
        BufferBuilder buffer = new BufferBuilder(BUFFER, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (Profile profile : profiles) {
            Vec3 across = profile.across();
            Vec3 aLow = profile.a().subtract(across.scale(profile.w0()));
            Vec3 bLow = profile.b().subtract(across.scale(profile.w1()));
            Vec3 bHigh = profile.b().add(across.scale(profile.w1()));
            Vec3 aHigh = profile.a().add(across.scale(profile.w0()));
            shaderVertex(buffer, matrix, camera, aLow, profile.u0(), 0F, profile.rgb(), profile.alpha0());
            shaderVertex(buffer, matrix, camera, bLow, profile.u1(), 0F, profile.rgb(), profile.alpha1());
            shaderVertex(buffer, matrix, camera, bHigh, profile.u1(), 1F, profile.rgb(), profile.alpha1());
            shaderVertex(buffer, matrix, camera, aHigh, profile.u0(), 1F, profile.rgb(), profile.alpha0());
        }
        MeshData mesh = buffer.build();
        if (mesh == null) {
            BUFFER.clear();
            return;
        }
        draw(RIFT, mesh);
    }

    private static void shaderVertex(BufferBuilder buffer, Matrix4f matrix, Vec3 camera, Vec3 point, float u,
                                     float v, int rgb, float alpha) {
        buffer.addVertex(matrix, (float) (point.x - camera.x), (float) (point.y - camera.y),
                        (float) (point.z - camera.z))
                .setColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (Mth.clamp(alpha, 0F, 1F) * 255F))
                .setUv(Mth.clamp(u, 0F, 1F), Mth.clamp(v, 0F, 1F));
    }

    /**
     * No-shader path: Position / Color only, so it can never write a texture coordinate into a
     * shader that has no UV attribute. The transverse soft profile of the shader is baked into the
     * vertex alphas of {@link #SOFT_BANDS} soft bands, and the along gradient of the fragment stage
     * into the vertex alpha, so the silhouette, tint and clock match the shader path.
     */
    private static void drawFallback(List<Profile> profiles, Matrix4f matrix, Vec3 camera) {
        BufferBuilder buffer = new BufferBuilder(BUFFER, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (Profile profile : profiles) {
            Vec3 across = profile.across();
            float along0 = .65F + .35F * Mth.clamp(profile.u0(), 0F, 1F);
            float along1 = .65F + .35F * Mth.clamp(profile.u1(), 0F, 1F);
            for (int band = 0; band < SOFT_BANDS; band++) {
                float low = -1F + 2F * band / SOFT_BANDS;
                float high = -1F + 2F * (band + 1) / SOFT_BANDS;
                float centre = (low + high) * .5F;
                float soft = softProfile(centre);
                Vec3 aLow = profile.a().add(across.scale(profile.w0() * low));
                Vec3 bLow = profile.b().add(across.scale(profile.w1() * low));
                Vec3 bHigh = profile.b().add(across.scale(profile.w1() * high));
                Vec3 aHigh = profile.a().add(across.scale(profile.w0() * high));
                flatVertex(buffer, matrix, camera, aLow, profile.rgb(), profile.alpha0() * along0 * soft);
                flatVertex(buffer, matrix, camera, bLow, profile.rgb(), profile.alpha1() * along1 * soft);
                flatVertex(buffer, matrix, camera, bHigh, profile.rgb(), profile.alpha1() * along1 * soft);
                flatVertex(buffer, matrix, camera, aHigh, profile.rgb(), profile.alpha0() * along0 * soft);
            }
        }
        MeshData mesh = buffer.build();
        if (mesh == null) {
            BUFFER.clear();
            return;
        }
        draw(FALLBACK, mesh);
    }

    /** The fragment stage's transverse profile, sampled at a band centre: {@code (1 - a^2)^2}. */
    private static float softProfile(float across) {
        float absolute = Math.min(1F, Math.abs(across));
        float edge = 1F - absolute * absolute;
        return edge * edge;
    }

    private static void flatVertex(BufferBuilder buffer, Matrix4f matrix, Vec3 camera, Vec3 point, int rgb,
                                   float alpha) {
        buffer.addVertex(matrix, (float) (point.x - camera.x), (float) (point.y - camera.y),
                        (float) (point.z - camera.z))
                .setColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (Mth.clamp(alpha, 0F, 1F) * 255F));
    }

    private static void draw(RenderType type, MeshData mesh) {
        try {
            type.setupRenderState();
            BufferUploader.drawWithShader(mesh);
        } finally {
            type.clearRenderState();
            BUFFER.clear();
        }
    }

    private static boolean finite(Vec3 value) {
        return Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
    }

    private static boolean finite(Vector4f value) {
        return Float.isFinite(value.x) && Float.isFinite(value.y) && Float.isFinite(value.z)
                && Float.isFinite(value.w);
    }
}
