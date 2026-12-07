package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.network.GunShotPayload;
import dev.likeazusa2.mekanismarmory.common.network.GunImpactPayload;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

/**
 * World visual of accepted LASER and RADIATION shots: a short, bright, depth-tested translucent additive beam drawn as
 * camera-relative crossed ribbons between the real server endpoints.
 *
 * <p>Only {@link GunMode#LASER} and {@link GunMode#RADIATION} produce a beam; every other mode (kinetic rounds, acid) is
 * drawn by the projectile entity renderer instead. The end endpoint is re-clipped against the world on receipt with
 * {@link net.minecraft.world.level.Level#clip}, so the visual can never extend past a wall even if a payload were forged.
 *
 * <p>Beams have a short lifetime and a bounded collection; the whole collection is dropped on world change and
 * disconnect. Nothing here changes gameplay.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class GunBeamRenderer {

    /** Lifetime of a beam, in ticks. */
    private static final float LIFETIME = 3.5F;
    /** Safety bound on the live beam list. */
    private static final int MAX_BEAMS = 64;
    /** Half-width of the thin bright core, in blocks. */
    private static final float CORE_HALF = .012F;
    /** Half-width of the soft glow around the core, in blocks. */
    private static final float GLOW_HALF = .045F;

    private static final int LASER_CORE_RGB = 0xFF3B30;
    private static final int LASER_GLOW_RGB = 0xFF7A55;
    private static final int RADIATION_CORE_RGB = 0x9CFF6A;
    private static final int RADIATION_GLOW_RGB = 0xB56BFF;

    private static final ByteBufferBuilder BUFFER = new ByteBufferBuilder(8192);

    private static final RenderType BEAM = RenderType.create("mekanismarmory_gun_beam",
          DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 1536, false, true,
          RenderType.CompositeState.builder()
                .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                .setCullState(RenderStateShard.NO_CULL)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                .createCompositeState(false));

    private static final List<Beam> BEAMS = new ArrayList<>();

    private GunBeamRenderer() {
    }

    private record Beam(Vec3 from, Vec3 to, GunMode mode, long startTick, UUID shooter, long shotId) {
    }

    /**
     * Adds one accepted shot to the world visual. Non-beam modes are ignored here (they are drawn by the projectile
     * renderer). The end endpoint is re-clipped against the world as a defense.
     *
     * @param payload accepted-shot payload
     * @param level   current client level
     */
    static void addShot(GunShotPayload payload, ClientLevel level) {
        GunMode mode = payload.mode();
        if (mode != GunMode.LASER && mode != GunMode.RADIATION) {
            return;
        }
        Vec3 from = new Vec3(payload.fromX(), payload.fromY(), payload.fromZ());
        Vec3 to = new Vec3(payload.toX(), payload.toY(), payload.toZ());
        Vec3 clipped = clipToWorld(level, from, to);
        if (clipped == null) {
            return;
        }
        if (BEAMS.size() >= MAX_BEAMS) {
            BEAMS.remove(0);
        }
        BEAMS.add(new Beam(from, clipped, mode, level.getGameTime(), payload.shooterUuid(), payload.shotId()));
    }

    static void onImpact(GunImpactPayload hit) {
        for (int i = 0; i < BEAMS.size(); i++) {
            Beam beam = BEAMS.get(i);
            if (beam.shotId() == hit.shotId() && beam.shooter().equals(hit.shooterUuid())) {
                BEAMS.set(i, new Beam(beam.from(), new Vec3(hit.x(), hit.y(), hit.z()), beam.mode(),
                      beam.startTick(), beam.shooter(), beam.shotId()));
            }
        }
    }

    /**
     * Re-clips the segment against real blocks so the beam cannot pass through a wall. Returns the (possibly shortened)
     * end point, or {@code null} when the segment is degenerate.
     */
    private static Vec3 clipToWorld(ClientLevel level, Vec3 from, Vec3 to) {
        if (!finite(from) || !finite(to) || from.distanceToSqr(to) < 1.0E-6) {
            return null;
        }
        //A bare null is ambiguous between ClipContext's Entity and CollisionContext overloads; this is a pure visual clip with
        //no entity shape, so the empty collision context is the exact native meaning it needs.
        BlockHitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
              ClipContext.Fluid.NONE, CollisionContext.empty()));
        if (hit.getType() == HitResult.Type.BLOCK) {
            //Nudge the visual slightly off the hit face along its outward normal so it neither z-fights nor sinks into the
            //wall. The face direction points away from the block, so the offset must be positive.
            return hit.getLocation().add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(.02));
        }
        return to;
    }

    // ------------------------------------------------------------------ render

    @SubscribeEvent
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
        if (BEAMS.isEmpty()) {
            return;
        }
        float partial = minecraft.getTimer().getGameTimeDeltaPartialTick(false);
        double now = level.getGameTime() + (double) partial;
        Matrix4f matrix = event.getPoseStack().last().pose();
        if (!matrix.isFinite()) {
            return;
        }
        Vec3 camera = event.getCamera().getPosition();

        BufferBuilder buffer = new BufferBuilder(BUFFER, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        boolean any = false;
        Iterator<Beam> iterator = BEAMS.iterator();
        while (iterator.hasNext()) {
            Beam beam = iterator.next();
            float age = (float) (now - beam.startTick());
            if (!Float.isFinite(age) || age < 0F) {
                continue;
            }
            if (age >= LIFETIME) {
                iterator.remove();
                continue;
            }
            float fade = 1F - age / LIFETIME;
            // The local view-model is drawn later with its own FOV. Its beam is emitted in that exact hand pass.
            if (WeaponMuzzleEffects.rifleHandPass(beam.shooter())) continue;
            Vec3 from = WeaponMuzzleEffects.currentRifleOrigin(beam.shooter(), beam.from());
            Vec3 to = clipToWorld(level, from, beam.to());
            if (to == null) continue;
            drawBeam(buffer, matrix, camera, new Beam(from, to, beam.mode(), beam.startTick(), beam.shooter(), beam.shotId()), age, fade);
            any = true;
        }
        if (!any) {
            BUFFER.clear();
            return;
        }
        MeshData mesh = buffer.build();
        if (mesh == null) {
            BUFFER.clear();
            return;
        }
        draw(mesh);
    }

    /** Called from the animated barrel's real BEWLR pose, after the native first-person display transform. */
    public static void renderFirstPerson(UUID shooter, PoseStack pose, Vec3 muzzleWorld) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !WeaponMuzzleEffects.rifleHandPass(shooter) || BEAMS.isEmpty()) return;
        double now = mc.level.getGameTime() + mc.getTimer().getGameTimeDeltaPartialTick(false);
        BufferBuilder buffer = new BufferBuilder(BUFFER, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        boolean any = false;
        for (Beam beam : BEAMS) {
            float age = (float) (now - beam.startTick());
            if (!beam.shooter().equals(shooter) || age < 0 || age >= LIFETIME) continue;
            Vec3 endpoint = clipToWorld(mc.level, muzzleWorld, beam.to());
            if (endpoint == null) continue;
            Vec3 from = WeaponMuzzleEffects.worldToModel(muzzleWorld, pose);
            Vec3 to = WeaponMuzzleEffects.worldToModel(endpoint, pose);
            drawBeam(buffer, pose.last().pose(), Vec3.ZERO,
                  new Beam(from, to, beam.mode(), beam.startTick(), shooter, beam.shotId()), age, 1 - age / LIFETIME);
            any = true;
        }
        if (!any) { BUFFER.clear(); return; }
        MeshData mesh = buffer.build();
        if (mesh != null) draw(mesh); else BUFFER.clear();
    }

    private static void drawBeam(BufferBuilder buffer, Matrix4f matrix, Vec3 camera, Beam beam, float age,
                                 float fade) {
        Vec3 from = beam.from();
        Vec3 to = beam.to();
        Vec3 axis = to.subtract(from);
        if (axis.lengthSqr() < 1.0E-8) {
            return;
        }
        Vec3 dir = axis.normalize();
        // Two perpendicular axes for crossed ribbons, camera-independent so the beam reads from any angle.
        Vec3 side = dir.cross(new Vec3(0, 1, 0));
        if (side.lengthSqr() < 1.0E-6) {
            side = dir.cross(new Vec3(1, 0, 0));
        }
        side = side.normalize();
        Vec3 up = dir.cross(side).normalize();

        boolean radiation = beam.mode() == GunMode.RADIATION;
        int coreRgb = radiation ? RADIATION_CORE_RGB : LASER_CORE_RGB;
        int glowRgb = radiation ? RADIATION_GLOW_RGB : LASER_GLOW_RGB;
        // Radiation pulses; the laser stays a steady bright core.
        float pulse = radiation ? .7F + .3F * Mth.sin(age * 1.9F) : 1F;
        float coreAlpha = (radiation ? .85F : .95F) * fade * pulse;
        float glowAlpha = (radiation ? .35F : .30F) * fade * pulse;

        // Glow first (broad), then the bright core on top.
        ribbon(buffer, matrix, camera, from, to, side, GLOW_HALF, glowRgb, glowAlpha);
        ribbon(buffer, matrix, camera, from, to, up, GLOW_HALF, glowRgb, glowAlpha);
        ribbon(buffer, matrix, camera, from, to, side, CORE_HALF, coreRgb, coreAlpha);
        ribbon(buffer, matrix, camera, from, to, up, CORE_HALF, coreRgb, coreAlpha);

        if (radiation) {
            // A few short pulsating rings along the beam for the radiation family.
            drawRings(buffer, matrix, camera, from, to, side, up, age, fade);
        }
    }

    /** One crossed ribbon quad strip from {@code from} to {@code to} along {@code across}. */
    private static void ribbon(BufferBuilder buffer, Matrix4f matrix, Vec3 camera, Vec3 from, Vec3 to,
                               Vec3 across, float halfWidth, int rgb, float alpha) {
        Vec3 a0 = from.subtract(across.scale(halfWidth));
        Vec3 a1 = from.add(across.scale(halfWidth));
        Vec3 b0 = to.subtract(across.scale(halfWidth));
        Vec3 b1 = to.add(across.scale(halfWidth));
        vertex(buffer, matrix, camera, a0, rgb, 0F);
        vertex(buffer, matrix, camera, b0, rgb, 0F);
        vertex(buffer, matrix, camera, b1, rgb, alpha);
        vertex(buffer, matrix, camera, a1, rgb, alpha);
    }

    private static void drawRings(BufferBuilder buffer, Matrix4f matrix, Vec3 camera, Vec3 from, Vec3 to,
                                  Vec3 side, Vec3 up, float age, float fade) {
        Vec3 axis = to.subtract(from);
        int rings = 4;
        for (int i = 1; i <= rings; i++) {
            float t = (float) i / (rings + 1);
            float wobble = .5F + .5F * Mth.sin(age * 2.4F + i * 1.3F);
            float radius = .05F + .05F * wobble;
            Vec3 centre = from.add(axis.scale(t));
            float alpha = .5F * fade * wobble;
            int rgb = RADIATION_GLOW_RGB;
            // A flat quad ring approximated by two crossed thin quads at this centre.
            Vec3 s = side.scale(radius);
            Vec3 u = up.scale(radius);
            vertex(buffer, matrix, camera, centre.subtract(s), rgb, 0F);
            vertex(buffer, matrix, camera, centre.subtract(u), rgb, 0F);
            vertex(buffer, matrix, camera, centre.add(u), rgb, alpha);
            vertex(buffer, matrix, camera, centre.add(s), rgb, alpha);
            vertex(buffer, matrix, camera, centre.add(s), rgb, alpha);
            vertex(buffer, matrix, camera, centre.add(u), rgb, alpha);
            vertex(buffer, matrix, camera, centre.subtract(u), rgb, alpha);
            vertex(buffer, matrix, camera, centre.subtract(s), rgb, 0F);
        }
    }

    private static void vertex(BufferBuilder buffer, Matrix4f matrix, Vec3 camera, Vec3 point, int rgb, float alpha) {
        buffer.addVertex(matrix, (float) (point.x - camera.x), (float) (point.y - camera.y),
                    (float) (point.z - camera.z))
              .setColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (Mth.clamp(alpha, 0F, 1F) * 255F));
    }

    private static void draw(MeshData mesh) {
        try {
            BEAM.setupRenderState();
            BufferUploader.drawWithShader(mesh);
        } finally {
            BEAM.clearRenderState();
            BUFFER.clear();
        }
    }

    /** Drops every live beam; used for world change, disconnect and resource reload. */
    public static void clearWorld() {
        BEAMS.clear();
        BUFFER.clear();
        WeaponMuzzleEffects.clear();
    }

    private static boolean finite(Vec3 value) {
        return Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
    }
}
