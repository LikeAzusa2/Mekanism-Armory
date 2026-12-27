package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunBeamAim;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunShotSpec;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.network.GunBeamStopPayload;
import dev.likeazusa2.mekanismarmory.common.network.GunImpactPayload;
import dev.likeazusa2.mekanismarmory.common.network.GunShotPayload;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * World visual of accepted LASER and RADIATION shots: a sustained, bright, depth-tested translucent additive beam drawn as
 * camera-relative crossed ribbons from the real animated muzzle along the current shooter aim.
 *
 * <p>Only {@link GunMode#LASER} and {@link GunMode#RADIATION} produce a beam; every other mode (kinetic rounds, acid) is
 * drawn by the projectile entity renderer instead. Each visual sample uses {@link GunCollision} to stop at current entity
 * surfaces, walls and unloaded boundaries. Accepted server shots only grant the short visual lease; gameplay is unchanged.
 *
 * <p>Beams have a short lifetime and a bounded collection; the whole collection is dropped on world change and
 * disconnect. Nothing here changes gameplay.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class GunBeamRenderer {

    /** Allow two ticks for receipt and client dispatch of the next pulse, then one tick to fade if it never arrives. */
    private static final float BEAM_LEASE_MARGIN = 3.0F;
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
    @Nullable
    private static ClientLevel world;

    private GunBeamRenderer() {
    }

    private record Beam(Vec3 from, Vec3 to, GunMode mode, long startTick, UUID shooter, long shotId,
                        int shooterId, double range, @Nullable GunImpactPayload impact) {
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
        syncWorld(level);
        Entity shooter = level.getEntity(payload.shooterId());
        if (!(shooter instanceof Player) || !payload.shooterUuid().equals(shooter.getUUID())) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        boolean local = minecraft.player == shooter;
        if (local && !GunInputHandler.isBeamContextActive(mode)) {
            stopLocal(payload.shooterUuid());
            return;
        }
        if (!GunBeamLifecycle.accept(payload.shooterUuid(), payload.shotId(), local)) {
            return;
        }
        Vec3 from = new Vec3(payload.fromX(), payload.fromY(), payload.fromZ());
        Vec3 to = new Vec3(payload.toX(), payload.toY(), payload.toZ());
        Vec3 clipped = clipToWorld(level, from, to);
        if (clipped == null) {
            return;
        }
        //A held beam updates its endpoint at each authoritative pulse instead of stacking single-shot ribbons.
        BEAMS.removeIf(beam -> beam.shooter().equals(payload.shooterUuid()));
        if (BEAMS.size() >= MAX_BEAMS) {
            BEAMS.remove(0);
        }
        BEAMS.add(new Beam(from, clipped, mode, level.getGameTime(), payload.shooterUuid(), payload.shotId(),
              payload.shooterId(), payload.range(), null));
    }

    /** Opens the local visual gate only for a newly armed trigger. */
    static void beginLocal(UUID shooter) {
        GunBeamLifecycle.beginLocal(shooter);
    }

    /** Ends the local light before the server round trip, and rejects late receipts while the trigger is released. */
    static void stopLocal(@Nullable UUID shooter) {
        if (shooter == null) {
            return;
        }
        GunBeamLifecycle.stopLocal(shooter);
        GunSounds.stopBeam(shooter);
        BEAMS.removeIf(beam -> beam.shooter().equals(shooter));
    }

    /** Called only by the client-bound visual stop handler. A delayed stop never removes a newer accepted stream. */
    public static void onAuthoritativeStop(GunBeamStopPayload payload) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        syncWorld(level);
        Entity shooter = level.getEntity(payload.shooterId());
        if (shooter != null && !payload.shooterUuid().equals(shooter.getUUID())) {
            return;
        }
        GunBeamLifecycle.stopAuthoritative(payload.shooterUuid(), payload.lastAcceptedShot());
        if (BEAMS.removeIf(beam -> beam.shooter().equals(payload.shooterUuid()) && beam.shooterId() == payload.shooterId()
              && beam.shotId() <= payload.lastAcceptedShot())) {
            GunSounds.stopBeam(payload.shooterUuid());
        }
    }

    static void onImpact(GunImpactPayload hit) {
        for (int i = 0; i < BEAMS.size(); i++) {
            Beam beam = BEAMS.get(i);
            if (beam.shotId() == hit.shotId() && beam.shooter().equals(hit.shooterUuid())) {
                BEAMS.set(i, new Beam(beam.from(), new Vec3(hit.x(), hit.y(), hit.z()), beam.mode(),
                      beam.startTick(), beam.shooter(), beam.shotId(), beam.shooterId(), beam.range(), hit));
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
        return GunCollision.traceBlocks(level, from, to).getLocation();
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
        syncWorld(level);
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
            float lifetime = lifetime(beam.mode());
            if (!Float.isFinite(age) || age < 0F) {
                continue;
            }
            if (age >= lifetime) {
                iterator.remove();
                continue;
            }
            Player shooter = liveShooter(level, beam);
            if (shooter == null) {
                iterator.remove();
                continue;
            }
            //The lease is only a fallback; release and server stops remove the beam immediately.
            float fade = Mth.clamp(lifetime - age, 0F, 1F);
            // The local view-model is drawn later with its own FOV. Its beam is emitted in that exact hand pass.
            if (WeaponMuzzleEffects.rifleHandPass(beam.shooter())) continue;
            Vec3 muzzle = WeaponMuzzleEffects.currentRifleOrigin(beam.shooter(),
                  WeaponMuzzle.nominal(shooter, WeaponMuzzle.Kind.RIFLE, partial));
            GunBeamAim.Segment segment = GunBeamAim.sample(shooter, muzzle, beam.mode(), beam.range(), partial, beam.impact());
            drawBeam(buffer, matrix, camera, new Beam(segment.from(), segment.to(), beam.mode(), beam.startTick(),
                  beam.shooter(), beam.shotId(), beam.shooterId(), beam.range(), beam.impact()), age, fade);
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
            float lifetime = lifetime(beam.mode());
            if (!beam.shooter().equals(shooter) || age < 0 || age >= lifetime) continue;
            Player shooterPlayer = liveShooter(mc.level, beam);
            if (shooterPlayer == null) continue;
            GunBeamAim.Segment segment = GunBeamAim.sample(shooterPlayer, muzzleWorld, beam.mode(), beam.range(),
                  mc.getTimer().getGameTimeDeltaPartialTick(false), beam.impact());
            Vec3 from = WeaponMuzzleEffects.worldToModel(segment.from(), pose);
            Vec3 to = WeaponMuzzleEffects.worldToModel(segment.to(), pose);
            drawBeam(buffer, pose.last().pose(), Vec3.ZERO,
                  new Beam(from, to, beam.mode(), beam.startTick(), shooter, beam.shotId(), beam.shooterId(), beam.range(), beam.impact()), age,
                  Mth.clamp(lifetime - age, 0F, 1F));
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

    /** Sound shares the accepted beam's lease and identity, independent of frames and camera passes. */
    static void refreshSounds(ClientLevel level) {
        if (level != world) return;
        for (Beam beam : BEAMS) {
            long age = level.getGameTime() - beam.startTick();
            if (age < 0 || age >= lifetime(beam.mode())) continue;
            Player owner = liveShooter(level, beam);
            if (owner != null) GunSounds.beam(level, beam.shooter(), owner.getEyePosition(), beam.mode());
        }
    }

    private static float lifetime(GunMode mode) {
        int interval = mode == GunMode.RADIATION ? GunShotSpec.RADIATION_INTERVAL_TICKS : GunShotSpec.LASER_INTERVAL_TICKS;
        return Math.max(8.0F, interval + BEAM_LEASE_MARGIN);
    }

    @Nullable
    private static Player liveShooter(ClientLevel level, Beam beam) {
        Entity entity = level.getEntity(beam.shooterId());
        if (!(entity instanceof Player player) || !beam.shooter().equals(player.getUUID()) || !player.isAlive()
              || player.isRemoved() || player.isSpectator() || !(player.getMainHandItem().getItem() instanceof MekaRifleItem)
              || GunState.getMode(player.getMainHandItem()) != beam.mode()) {
            return null;
        }
        if (Minecraft.getInstance().player == player && !GunInputHandler.isBeamContextActive(beam.mode())) {
            GunBeamLifecycle.stopLocal(beam.shooter());
            return null;
        }
        return player;
    }

    private static void syncWorld(ClientLevel level) {
        if (world != level) {
            clearWorld();
            world = level;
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
        for (Beam beam : BEAMS) GunSounds.stopBeam(beam.shooter());
        BEAMS.clear();
        BUFFER.clear();
        GunBeamLifecycle.clear();
        world = null;
        WeaponMuzzleEffects.clear();
    }

    private static boolean finite(Vec3 value) {
        return Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
    }
}
