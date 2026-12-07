package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.fx.RifleParticles;
import dev.likeazusa2.mekanismarmory.client.gun.fx.RifleParticles.Kind;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.network.SniperImpactPayload;
import dev.likeazusa2.mekanismarmory.common.network.SniperShotPayload;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Matrix4f;

/** Bounded presentation of real releases and contacts. Geometry remains visible at every particle setting. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class SniperShotEffects {
    private static final double JOIN = WeaponMuzzle.VISUAL_JOIN_DISTANCE;
    private static final ByteBufferBuilder MEMORY = new ByteBufferBuilder(32_768);
    private static final RenderType GLOW = RenderType.create("mekanismarmory_sniper_discharge",
          DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 8192, false, true,
          RenderType.CompositeState.builder().setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST).setCullState(RenderStateShard.NO_CULL)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));
    private static final Map<UUID, Double> SEEN = new LinkedHashMap<>();
    private static final Map<HitKey, Double> HITS = new LinkedHashMap<>();
    private static final Map<UUID, SniperImpactPayload> TERMINALS = new LinkedHashMap<>();
    private static final List<Flight> FLIGHTS = new ArrayList<>();
    private static final List<Contact> CONTACTS = new ArrayList<>();
    private static ClientLevel world;
    private static double recoilStart = -100;
    private static boolean recoilScoped;
    private static float recoilScale = 1F;

    private SniperShotEffects() { }
    private record HitKey(UUID shot, int index) { }
    private record Contact(SniperImpactPayload hit, double start) { }
    private record Frame(Matrix4f matrix, Vec3 camera, PoseStack hand) {
        Vec3 project(Vec3 p) { return hand == null ? p.subtract(camera) : WeaponMuzzleEffects.worldToModel(p, hand); }
    }
    private static final class Flight {
        final SniperShotPayload shot;
        final double start;
        Vec3 end;
        Flight(SniperShotPayload shot, double start) { this.shot = shot; this.start = start; end = shot.endpoint(); }
        double distance() { return shot.origin().distanceTo(end); }
        double speed() { return shot.velocity().length(); }
        Vec3 point(double d) { return shot.origin().lerp(end, distance() < 1E-6 ? 0 : Mth.clamp(d / distance(), 0, 1)); }
        double life() { return distance() / speed() + 4; }
    }

    /** Independent of entity tracking and phase animation; duplicate receipts cannot replay sound or recoil. */
    public static boolean onShot(SniperShotPayload shot) {
        sync();
        if (world == null) return false;
        var entity = world.getEntity(shot.shooterId());
        if (entity != null && !entity.getUUID().equals(shot.shooter())) return false;
        double now = now();
        if (SEEN.putIfAbsent(shot.shot(), now) != null) return false;
        trim(SEEN, 512);
        Flight flight = new Flight(shot, now);
        SniperImpactPayload terminal = TERMINALS.get(shot.shot());
        if (terminal != null) flight.end = terminal.point();
        if (FLIGHTS.size() >= 96) FLIGHTS.removeFirst();
        FLIGHTS.add(flight);
        SniperSounds.fire(shot);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getUUID().equals(shot.shooter())) {
            recoilStart = now; recoilScoped = SniperView.adsProgress(0) > .5F;
            recoilScale = dev.likeazusa2.mekanismarmory.client.omega.input.OmegaAbilityClientState.consumeRecoilScale(shot.shot());
        }
        return true;
    }

    public static void onImpact(SniperImpactPayload hit) {
        sync();
        if (world == null || HITS.putIfAbsent(new HitKey(hit.shot(), hit.index()), now()) != null) return;
        trim(HITS, 1024);
        if (hit.terminal()) {
            TERMINALS.put(hit.shot(), hit); trim(TERMINALS, 512);
            for (Flight f : FLIGHTS) if (f.shot.shot().equals(hit.shot())) f.end = hit.point();
        }
        if (hit.material() == 6) return;
        if (CONTACTS.size() >= 128) CONTACTS.removeFirst();
        CONTACTS.add(new Contact(hit, now()));
        SniperSounds.impact(hit);
        int color = color(hit.ammo());
        Vec3 n = hit.normal(), side = side(n), up = n.cross(side);
        int count = hit.ammo() == SniperAmmoType.NULLPOINT ? 12 : hit.material() == 1 ? 14 : 9;
        Kind kind = hit.material() == 2 || hit.material() == 3 ? Kind.DUST : hit.material() == 4 ? Kind.SMOKE : Kind.SPARK;
        for (int i = 0; i < count; i++) {
            double a = i * 2.399963 + hit.shot().hashCode() * .01;
            Vec3 velocity = n.scale(.06 + i * .012).add(side.scale(Math.cos(a) * .20)).add(up.scale(Math.sin(a) * .20));
            RifleParticles.emit(world, hit.ammo() == SniperAmmoType.NULLPOINT ? Kind.ENERGY : kind,
                  hit.point().add(n.scale(.025)), velocity, color, .65F + i * .03F);
        }
        if (hit.material() < 3) RifleParticles.emit(world, Kind.SMOKE, hit.point().add(n.scale(.04)),
              n.scale(.015).add(0, .025, 0), 0x829494, 1.3F);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        sync();
        if (world == null) return;
        double now = now();
        FLIGHTS.removeIf(f -> now - f.start > f.life());
        CONTACTS.removeIf(c -> now - c.start > 10);
        SEEN.values().removeIf(t -> now - t > 200);
        HITS.values().removeIf(t -> now - t > 200);
        TERMINALS.values().removeIf(p -> world.getGameTime() - p.gameTime() > 200);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    /** Visual camera impulse only; never changes player rotation or the authoritative aiming direction. */
    @SubscribeEvent public static void camera(ViewportEvent.ComputeCameraAngles event) {
        Minecraft mc = Minecraft.getInstance();
        if (world != mc.level || mc.player == null || mc.getCameraEntity() != mc.player
              || !mc.options.getCameraType().isFirstPerson() || !(mc.player.getMainHandItem().getItem() instanceof MekaSniperItem)) return;
        double age = now() - recoilStart;
        if (age >= 0 && age < 8) event.setPitch(event.getPitch() - recoil(age, recoilScoped) * recoilScale);
    }
    public static float recoil(double age, boolean scoped) {
        if (!Double.isFinite(age) || age < 0 || age >= 8) return 0;
        return (float) ((scoped ? .65 : .95) * (1 - Math.exp(-age * 9)) * Math.exp(-age * .62)
              * Math.min(1, (8 - age) / 2));
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        sync();
        if (world == null || FLIGHTS.isEmpty() && CONTACTS.isEmpty()) return;
        Frame frame = new Frame(event.getPoseStack().last().pose(), event.getCamera().getPosition(), null);
        draw(frame, null, Vec3.ZERO);
    }

    public static boolean handPass(UUID shooter) {
        Minecraft mc = Minecraft.getInstance();
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(false);
        return WeaponMuzzleEffects.firstPerson(shooter) && mc.player != null && !mc.player.isSpectator() && !mc.player.isSleeping()
              && mc.player.getMainHandItem().getItem() instanceof MekaSniperItem && SniperView.adsProgress(partial) < .999F;
    }
    /** Current fixed-part matrix and native hand FOV; first-frame discharge does not use last frame's muzzle. */
    public static void renderFirstPerson(UUID shooter, PoseStack pose, Vec3 muzzle) {
        if (world == Minecraft.getInstance().level && world != null && handPass(shooter)) {
            draw(new Frame(pose.last().pose(), Vec3.ZERO, pose), shooter, muzzle);
        }
    }

    private static void draw(Frame frame, UUID handShooter, Vec3 handMuzzle) {
        BufferBuilder b = new BufferBuilder(MEMORY, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        double now = now();
        for (Flight f : FLIGHTS) {
            boolean local = handPass(f.shot.shooter());
            if (handShooter != null && !f.shot.shooter().equals(handShooter)) continue;
            double age = now - f.start;
            if (age < 0 || age > f.life()) continue;
            Vec3 muzzle = handShooter != null ? handMuzzle : local ? f.shot.origin()
                  : WeaponMuzzleEffects.worldOrigin(f.shot.shooter(), WeaponMuzzle.Kind.SNIPER, f.shot.origin());
            Vec3 direction = f.shot.velocity().normalize();
            int color = color(f.shot.ammo());
            if (age < 2 && (handShooter != null || !local)) discharge(b, frame, muzzle, direction, color, age);
            double head = Math.min(f.distance(), age * f.speed());
            double from = Math.max(0, (age - 3) * f.speed()), to = head;
            if (local) {
                if (handShooter != null) to = Math.min(to, JOIN);
                else from = Math.max(from, JOIN);
            }
            if (to <= from) continue;
            Vec3 side = side(direction), up = direction.cross(side);
            int pieces = Math.max(1, (int) Math.ceil((to - from) / 4));
            for (int i = 0; i < pieces; i++) {
                double a = Mth.lerp(i / (double) pieces, from, to), z = Mth.lerp((i + 1D) / pieces, from, to);
                // The wake decays behind the moving head; it is never a sustained laser beam.
                float fade = (float) Math.pow(Mth.clamp(1 - (age - z / f.speed()) / 3, 0, 1), 2);
                Vec3 p = attached(f, a, muzzle, age), q = attached(f, z, muzzle, age);
                boolean phase = f.shot.ammo() == SniperAmmoType.NULLPOINT;
                ribbon(b, frame, p, q, side, phase ? .036 : .028, color, fade * .22F);
                ribbon(b, frame, p, q, side, phase ? .009 : .006, 0xEDFFF9, fade * .78F);
                ribbon(b, frame, p, q, up, .005, color, fade * .62F);
                if (phase && i % 2 == 0) ring(b, frame, q, direction, .035 + .012 * Math.sin(i * 1.7), .006, color, fade * .35F);
            }
            if (age < f.distance() / f.speed()) {
                Vec3 p = attached(f, head, muzzle, age);
                ribbon(b, frame, p.subtract(direction.scale(.28)), p, side, .017, 0xFFFFFF, .95F);
                ribbon(b, frame, p.subtract(direction.scale(.28)), p, up, .017, color, .95F);
            }
        }
        if (handShooter == null) for (Contact c : CONTACTS) impact(b, frame, c, now - c.start);
        MeshData mesh = b.build();
        if (mesh == null) { MEMORY.clear(); return; }
        try { GLOW.setupRenderState(); BufferUploader.drawWithShader(mesh); }
        finally { GLOW.clearRenderState(); MEMORY.clear(); }
    }

    private static Vec3 attached(Flight f, double d, Vec3 muzzle, double age) {
        // Only the short release joins the current animated muzzle. History never follows later turns.
        double weight = age < 1.5 ? Math.max(0, 1 - d / Math.max(1E-5, Math.min(JOIN, f.distance()))) : 0;
        return f.point(d).add(muzzle.subtract(f.shot.origin()).scale(weight));
    }
    private static void discharge(BufferBuilder b, Frame f, Vec3 p, Vec3 d, int color, double age) {
        float alpha = (float) Math.pow(Math.max(0, 1 - age / 2), 2);
        Vec3 side = side(d), up = d.cross(side);
        double length = .5 * Math.max(0, 1 - age);
        if (length > .001) {
            ribbon(b, f, p, p.add(d.scale(length)), side, .07 * (1 - age), color, alpha * .7F);
            ribbon(b, f, p, p.add(d.scale(length)), up, .035, 0xF0FFF9, alpha);
        }
        ring(b, f, p.add(d.scale(.05 + age * .12)), d, .075 + age * .14, .012, color, alpha * .65F);
        // Four short, balanced electrode arcs; no screen-filling fireball.
        for (int i = 0; i < 4; i++) {
            double a = i * Math.PI / 2;
            Vec3 radial = side.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
            Vec3 q = p.add(radial.scale(.06)).add(d.scale(.02));
            Vec3 r = p.add(radial.scale(.14 + age * .04)).add(d.scale(.14));
            ribbon(b, f, q, r, side(r.subtract(q).normalize()), .007, color, alpha * .7F);
        }
    }
    private static void impact(BufferBuilder b, Frame f, Contact c, double age) {
        if (age < 0 || age > 10) return;
        SniperImpactPayload hit = c.hit;
        Vec3 p = hit.point().add(hit.normal().scale(.018)), n = hit.normal();
        boolean phase = hit.ammo() == SniperAmmoType.NULLPOINT;
        int color = !hit.accepted() && hit.targetId() >= 0 ? 0x9BB9C0 : color(hit.ammo());
        float fade = (float) Math.pow(1 - age / 10, 2);
        double radius = phase ? .08 + .48 * Math.pow(Math.min(1, age / 5), .6) : .04 + age * .045;
        ring(b, f, p, n, radius, .016 * (1 - age / 10), color, fade * .75F);
        if (phase) ring(b, f, p, n, Math.max(.025, .36 * (1 - age / 10)), .009, 0xFFF0C4, fade * .7F);
        Vec3 s = side(n), up = n.cross(s);
        if (age < 1.5) {
            ribbon(b, f, p.subtract(s.scale(.20)), p.add(s.scale(.20)), up, .023, 0xF4FFF6, (float) (1 - age / 1.5));
            ribbon(b, f, p.subtract(up.scale(.20)), p.add(up.scale(.20)), s, .023, color, (float) (1 - age / 1.5));
        }
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4 + (hit.shot().hashCode() & 15) * .1;
            Vec3 v = s.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
            Vec3 head = p.add(v.scale(.06 + age * .045)).add(n.scale(age * .008));
            Vec3 tail = head.subtract(v.scale(.055 + age * .003));
            ribbon(b, f, tail, head, n, .006, color, fade * .85F);
        }
    }
    private static void ring(BufferBuilder b, Frame f, Vec3 p, Vec3 normal, double r, double width, int color, float alpha) {
        Vec3 s = side(normal), u = normal.cross(s);
        for (int i = 0; i < 32; i++) {
            double a = i * Math.PI / 16, z = (i + 1) * Math.PI / 16;
            Vec3 av = s.scale(Math.cos(a)).add(u.scale(Math.sin(a))), zv = s.scale(Math.cos(z)).add(u.scale(Math.sin(z)));
            quad(b, f, p.add(av.scale(r - width)), p.add(zv.scale(r - width)), p.add(zv.scale(r + width)), p.add(av.scale(r + width)), color, alpha);
        }
    }
    private static void ribbon(BufferBuilder b, Frame f, Vec3 p, Vec3 q, Vec3 across, double w, int rgb, float alpha) {
        Vec3 s = across.scale(w);
        quad(b, f, p.subtract(s), q.subtract(s), q.add(s), p.add(s), rgb, alpha);
    }
    private static void quad(BufferBuilder b, Frame f, Vec3 a, Vec3 c, Vec3 d, Vec3 e, int rgb, float alpha) {
        vertex(b, f, a, rgb, alpha); vertex(b, f, c, rgb, alpha); vertex(b, f, d, rgb, alpha); vertex(b, f, e, rgb, alpha);
    }
    private static void vertex(BufferBuilder b, Frame f, Vec3 p, int rgb, float alpha) {
        Vec3 q = f.project(p);
        b.addVertex(f.matrix, (float) q.x, (float) q.y, (float) q.z)
              .setColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (255 * Mth.clamp(alpha, 0, 1)));
    }
    private static Vec3 side(Vec3 d) {
        Vec3 s = d.cross(new Vec3(0, 1, 0));
        return (s.lengthSqr() < 1E-6 ? d.cross(new Vec3(1, 0, 0)) : s).normalize();
    }
    private static int color(SniperAmmoType ammo) { return ammo == SniperAmmoType.NULLPOINT ? 0xFFE3A1 : 0x74F9D9; }
    private static double now() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? 0 : mc.level.getGameTime() + mc.getTimer().getGameTimeDeltaPartialTick(false);
    }
    private static void trim(Map<?, ?> map, int max) { while (map.size() > max) map.remove(map.keySet().iterator().next()); }
    public static boolean ownsProjectile(UUID shot) { return SEEN.containsKey(shot); }
    private static void sync() {
        ClientLevel level = Minecraft.getInstance().level;
        if (world != level) { clear(); world = level; }
    }
    public static void clear() {
        SEEN.clear(); HITS.clear(); TERMINALS.clear(); FLIGHTS.clear(); CONTACTS.clear();
        world = null; recoilStart = -100; MEMORY.clear();
    }
}
