package dev.likeazusa2.mekanismarmory.client.gun;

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
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.network.GunImpactPayload;
import dev.likeazusa2.mekanismarmory.common.network.GunShotPayload;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryItems;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Bounded presentation of authoritative shots/contacts; no projectile entity, damage or client hit prediction. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class RifleShotEffects {
    private static final int MAX_FLIGHTS = 192, MAX_CONTACTS = 128, MAX_HISTORY = 1024;
    private static final double JOIN = WeaponMuzzle.VISUAL_JOIN_DISTANCE;
    private static final ByteBufferBuilder MEMORY = new ByteBufferBuilder(32_768);
    private static final ByteBufferBuilder MODEL_MEMORY = new ByteBufferBuilder(8192);
    private static final MultiBufferSource.BufferSource MODEL_BUFFERS = MultiBufferSource.immediate(MODEL_MEMORY);
    private static final RenderType GLOW = layer("rifle_shot_glow", true);
    private static final RenderType LIQUID = layer("rifle_liquid", false);
    private static final Map<Key, Double> SEEN_SHOTS = new LinkedHashMap<>();
    private static final Map<ImpactKey, Double> SEEN_HITS = new LinkedHashMap<>();
    private static final Map<UUID, Heartbeat> STREAMS = new LinkedHashMap<>();
    private static final Map<Integer, Double> PROJECTILES = new LinkedHashMap<>();
    private static final List<Flight> FLIGHTS = new ArrayList<>();
    private static final List<Contact> CONTACTS = new ArrayList<>();
    private static ClientLevel world;

    private RifleShotEffects() { }

    private record Key(UUID shooter, long shot) { }
    private record ImpactKey(Key shot, int target, long x, long y, long z) {
        static ImpactKey terminal(Key key) { return new ImpactKey(key, -1, 0, 0, 0); }
        static ImpactKey of(GunImpactPayload hit) {
            Key key = new Key(hit.shooterUuid(), hit.shotId());
            return hit.mode() == GunMode.ACID ? new ImpactKey(key, hit.targetId(), Double.doubleToLongBits(hit.x()),
                  Double.doubleToLongBits(hit.y()), Double.doubleToLongBits(hit.z())) : terminal(key);
        }
    }
    private record Heartbeat(double tick, Vec3 origin) { }
    private record Contact(GunImpactPayload hit, Vec3 point, Vec3 normal, double start, Flight flight) { }
    private record Flight(Key key, GunMode mode, Vec3 origin, Vec3 velocity, Vec3 endpoint,
                          double distance, double start, double range, int seed) {
        double speed() { return velocity.length(); }
        double gravity() {
            return switch (mode) { case NORMAL -> .005; case ARMOR_PIERCING -> .003; case EXPLOSIVE -> .010; default -> 0; };
        }
        double lifetime() { return mode == GunMode.ACID ? distance / 4 + 2 : distance / speed() + .45; }
        Vec3 point(double distanceAlong) {
            double d = Mth.clamp(distanceAlong, 0, distance);
            if (d >= distance - 1E-6) return endpoint;
            double t = d / speed();
            return origin.add(velocity.scale(t)).add(0, -gravity() * t * t * .5, 0);
        }
    }

    private static RenderType layer(String name, boolean additive) {
        return RenderType.create("mekanismarmory_" + name, DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
              8192, false, true, RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(additive ? RenderStateShard.LIGHTNING_TRANSPARENCY : RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST).setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));
    }

    /** Returns false for a duplicate, allowing recoil and fire sound to share exactly the same receipt gate. */
    public static boolean onShot(GunShotPayload shot) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return false;
        GunClientState.ensureWorld(level);
        syncWorld(level);
        double now = now();
        Key key = new Key(shot.shooterUuid(), shot.shotId());
        if (shot.shotId() > 0 && SEEN_SHOTS.putIfAbsent(key, now) != null) return false;
        trim(SEEN_SHOTS, MAX_HISTORY);
        if (shot.projectileId() >= 0) {
            PROJECTILES.put(shot.projectileId(), now + 20);
            trim(PROJECTILES, MAX_FLIGHTS * 2);
        }
        GunBeamRenderer.addShot(shot, level);
        Vec3 origin = new Vec3(shot.fromX(), shot.fromY(), shot.fromZ());
        Vec3 endpoint = new Vec3(shot.toX(), shot.toY(), shot.toZ());
        if (shot.mode() == GunMode.ACID) {
            if (STREAMS.size() >= 128 && !STREAMS.containsKey(shot.shooterUuid())) {
                UUID oldest = STREAMS.keySet().iterator().next();
                GunSounds.streamLoop(level, oldest, STREAMS.remove(oldest).origin(), false);
            }
            STREAMS.put(shot.shooterUuid(), new Heartbeat(now, origin));
            GunSounds.streamLoop(level, shot.shooterUuid(), origin, true);
        }
        if (shot.mode().isBeam()) return true;
        Vec3 velocity = new Vec3(shot.velocityX(), shot.velocityY(), shot.velocityZ());
        if (velocity.lengthSqr() < 1E-6) {
            double speed = switch (shot.mode()) { case NORMAL -> 40; case ARMOR_PIERCING -> 48; case EXPLOSIVE -> 24; default -> 4; };
            velocity = endpoint.subtract(origin).normalize().scale(speed);
        }
        if (shot.mode() == GunMode.ACID) velocity = velocity.normalize().scale(4);
        double distance = Math.min(shot.range(), origin.distanceTo(endpoint));
        if (distance < 1E-5 || velocity.lengthSqr() < 1E-6
              || shot.mode() != GunMode.ACID && SEEN_HITS.containsKey(ImpactKey.terminal(key))) return true;
        if (FLIGHTS.size() >= MAX_FLIGHTS) FLIGHTS.removeFirst();
        FLIGHTS.add(new Flight(key, shot.mode(), origin, velocity, endpoint, distance, now, shot.range(), (int) shot.shotId()));
        return true;
    }

    public static void onImpact(GunImpactPayload hit) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        GunClientState.ensureWorld(level);
        syncWorld(level);
        Key key = new Key(hit.shooterUuid(), hit.shotId());
        double now = now();
        if (SEEN_HITS.putIfAbsent(ImpactKey.of(hit), now) != null) return;
        trim(SEEN_HITS, MAX_HISTORY);
        if (hit.mode().isBeam()) {
            GunBeamRenderer.onImpact(hit);
            return;
        }
        Flight closing = null;
        for (var iterator = FLIGHTS.iterator(); iterator.hasNext();) {
            Flight flight = iterator.next();
            if (flight.key().equals(key) && flight.mode() != GunMode.ACID) { closing = flight; iterator.remove(); }
        }
        Vec3 point = new Vec3(hit.x(), hit.y(), hit.z());
        Vec3 normal = new Vec3(hit.normalX(), hit.normalY(), hit.normalZ());
        if (normal.lengthSqr() < 1E-6) normal = closing == null ? new Vec3(0, 1, 0) : closing.velocity().normalize().scale(-1);
        normal = normal.normalize();
        if (CONTACTS.size() >= MAX_CONTACTS) CONTACTS.removeFirst();
        CONTACTS.add(new Contact(hit, point, normal, now, closing));
        GunSounds.playImpact(level, hit.mode(), hit.x(), hit.y(), hit.z(), hit.material());
        emitImpact(level, hit, point, normal);
    }

    public static void tick(ClientLevel level) {
        syncWorld(level);
        double tick = level.getGameTime();
        FLIGHTS.removeIf(f -> tick - f.start() > f.lifetime());
        CONTACTS.removeIf(c -> tick - c.start() > 12);
        SEEN_SHOTS.values().removeIf(t -> tick - t > 200);
        SEEN_HITS.values().removeIf(t -> tick - t > 200);
        PROJECTILES.values().removeIf(expires -> tick >= expires);
        STREAMS.entrySet().removeIf(entry -> {
            Heartbeat heartbeat = entry.getValue();
            boolean active = tick - heartbeat.tick() < 5;
            var shooter = level.getPlayerByUUID(entry.getKey());
            GunSounds.streamLoop(level, entry.getKey(), shooter == null ? heartbeat.origin() : shooter.position(), active);
            return !active;
        });
        // Sparse dressing is optional. The liquid volume and ballistic heads are always geometry.
        for (Flight flight : FLIGHTS) {
            if (flight.mode() != GunMode.ACID || ((level.getGameTime() + flight.seed()) & 1) != 0) continue;
            double d = Math.min(flight.distance(), Math.max(0, tick - flight.start()) * 4);
            if (d <= 0 || WeaponMuzzleEffects.rifleHandPass(flight.key().shooter()) && d < JOIN) continue;
            RifleParticles.emit(level, Kind.ACID_DROP, flight.point(d), flight.velocity().normalize().scale(.12).add(0, -.025, 0), 0xB7D955, .55F);
        }
    }

    private static void emitImpact(ClientLevel level, GunImpactPayload hit, Vec3 p, Vec3 n) {
        int rgb = color(hit.mode());
        Kind kind = hit.mode() == GunMode.ACID ? Kind.ACID_DROP : hit.material() == 4 ? Kind.ACID_MIST
              : hit.material() == 3 || hit.material() == 2 ? Kind.DUST : Kind.SPARK;
        int count = hit.mode() == GunMode.EXPLOSIVE && hit.accepted() ? 9 : hit.mode() == GunMode.ACID ? 4 : 3;
        Vec3 side = side(n), up = n.cross(side);
        for (int i = 0; i < count; i++) {
            double a = i * 2.399963 + hit.shotId() * .31;
            Vec3 velocity = n.scale(.04 + i * .013).add(side.scale(Math.cos(a) * .1)).add(up.scale(Math.sin(a) * .1));
            RifleParticles.emit(level, kind, p.add(n.scale(.025)), velocity, rgb, .55F + i * .035F);
        }
        if (hit.mode() == GunMode.EXPLOSIVE && hit.accepted()) {
            RifleParticles.emit(level, Kind.SMOKE, p.add(n.scale(.1)), new Vec3(0, .035, 0), 0x625A4C, 1.6F);
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) { clear(); return; }
        syncWorld(level);
        if (FLIGHTS.isEmpty() && CONTACTS.isEmpty()) return;
        Frame frame = new Frame(event.getPoseStack().last().pose(), event.getCamera().getPosition(), null);
        renderFlights(frame, null, Vec3.ZERO);
        renderContacts(frame);
        MODEL_BUFFERS.endBatch();
    }

    /** Executed after this frame's animated barrel and native hand projection have been sampled. */
    public static void renderFirstPerson(UUID shooter, PoseStack pose, Vec3 muzzle, MultiBufferSource buffers) {
        if (Minecraft.getInstance().level == null || !WeaponMuzzleEffects.rifleHandPass(shooter)) return;
        renderFlights(new Frame(pose.last().pose(), Vec3.ZERO, pose), shooter, muzzle);
        MODEL_BUFFERS.endBatch();
    }

    private record Frame(Matrix4f matrix, Vec3 camera, PoseStack hand) {
        Vec3 project(Vec3 point) { return hand == null ? point.subtract(camera) : WeaponMuzzleEffects.worldToModel(point, hand); }
    }

    private static void renderFlights(Frame frame, UUID handShooter, Vec3 handMuzzle) {
        double now = now();
        Map<UUID, Flight> currentAcid = new HashMap<>();
        for (Flight flight : FLIGHTS) {
            if (flight.mode() == GunMode.ACID && now - flight.start() < flight.lifetime()) {
                Flight previous = currentAcid.get(flight.key().shooter());
                if (previous == null || flight.start() >= previous.start()) currentAcid.put(flight.key().shooter(), flight);
            }
        }
        for (boolean liquid : new boolean[]{true, false}) {
            BufferBuilder buffer = new BufferBuilder(MEMORY, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (Flight flight : FLIGHTS) {
                if ((flight.mode() == GunMode.ACID) != liquid) continue;
                boolean local = WeaponMuzzleEffects.rifleHandPass(flight.key().shooter());
                if (handShooter != null && !flight.key().shooter().equals(handShooter)) continue;
                double age = Math.max(0, now - flight.start());
                if (age >= flight.lifetime()) continue;
                // All emitted liquid remains at its firing snapshot, even in the current-frame hand projection.
                Vec3 muzzle = liquid ? flight.origin()
                      : handShooter != null ? handMuzzle : local ? flight.origin()
                      : WeaponMuzzleEffects.currentRifleOrigin(flight.key().shooter(), flight.origin());
                double head = Math.min(flight.distance(), age * flight.speed());
                double tail = liquid ? Math.max(0, (age - 2) * 4)
                      : Math.max(0, head - switch (flight.mode()) { case NORMAL -> 6; case ARMOR_PIERCING -> 8; default -> 4.5; });
                double from = tail, to = head;
                if (local) {
                    if (handShooter != null) to = Math.min(to, JOIN);
                    else from = Math.max(from, JOIN);
                }
                float fade = liquid ? (float) Mth.clamp((flight.lifetime() - age) * 2, 0, 1)
                      : (float) Mth.clamp((flight.lifetime() - age) / .45, 0, 1);
                if (to > from) {
                    if (liquid) acid(buffer, frame, flight, from, to, fade);
                    else {
                        Vec3 a = attached(flight, from, muzzle), b = attached(flight, to, muzzle);
                        Vec3 direction = b.subtract(a).normalize();
                        Vec3 side = side(direction), up = direction.cross(side);
                        ribbon(buffer, frame, a, b, side, .027, color(flight.mode()), fade * .22F);
                        ribbon(buffer, frame, a, b, side, .006, color(flight.mode()), fade * .92F);
                        ribbon(buffer, frame, a, b, up, .006, 0xFFF6DC, fade * .7F);
                    }
                }
            }
            if (liquid) {
                for (Flight flight : currentAcid.values()) {
                    boolean local = WeaponMuzzleEffects.rifleHandPass(flight.key().shooter());
                    if (handShooter != null && !flight.key().shooter().equals(handShooter)
                          || handShooter == null && local) continue;
                    double age = Math.max(0, now - flight.start());
                    // One current paid two-tick nozzle connection, not a relocated historical volume.
                    if (age >= 2) continue;
                    double head = Math.min(flight.distance(), age * 4);
                    if (head <= 1E-5) continue;
                    Vec3 muzzle = handShooter != null ? handMuzzle
                          : WeaponMuzzleEffects.currentRifleOrigin(flight.key().shooter(), flight.origin());
                    Vec3 end = flight.point(Math.min(head, 1.15));
                    Vec3 direction = end.subtract(muzzle).normalize();
                    if (direction.lengthSqr() < 1E-8) continue;
                    Vec3 side = side(direction), up = direction.cross(side);
                    liquidSheet(buffer, frame, muzzle, muzzle, end, side, .026, .05, 0xBFDA68, .66F);
                    liquidSheet(buffer, frame, muzzle, muzzle, end, up, .026, .05, 0xDBE9A2, .5F);
                }
            }
            draw(buffer, liquid ? LIQUID : GLOW);
        }
        for (Flight flight : FLIGHTS) {
            if (flight.mode() == GunMode.ACID) continue;
            double age = Math.max(0, now - flight.start());
            if (age >= flight.distance() / flight.speed()) continue;
            boolean local = WeaponMuzzleEffects.rifleHandPass(flight.key().shooter());
            double head = Math.min(flight.distance(), age * flight.speed());
            if (handShooter != null && (!flight.key().shooter().equals(handShooter) || head > JOIN)) continue;
            if (handShooter == null && local && head < JOIN) continue;
            Vec3 muzzle = handShooter != null ? handMuzzle : local ? flight.origin()
                  : WeaponMuzzleEffects.currentRifleOrigin(flight.key().shooter(), flight.origin());
            bullet(frame, flight, attached(flight, head, muzzle), flight.velocity().normalize());
        }
    }

    private static Vec3 attached(Flight flight, double d, Vec3 muzzle) {
        return flight.point(d).add(muzzle.subtract(flight.origin()).scale(Math.max(0, 1 - d / JOIN)));
    }

    private static void acid(BufferBuilder buffer, Frame frame, Flight f, double from, double to, float fade) {
        Vec3 direction = f.velocity().normalize(), side = side(direction), up = direction.cross(side);
        Vec3 guard = f.origin();
        // A short dense liquid core breaks into broad, interrupted sheets and independent drops. No rotating helix.
        for (int strand = 0; strand < 9; strand++) {
            double angle = strand * 2.3999632297 + (f.seed() % 31) * .31;
            double radial = strand < 3 ? .10 + strand * .1 : .48 + (strand - 3) * .085;
            Vec3 across = side.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
            Vec3 previous = null;
            // The path starts at the actual emission point even when only its distant portion is still visible.
            int segments = Math.max(1, (int) Math.ceil(to * 2.5));
            for (int segment = 0; segment <= segments; segment++) {
                double d = to * segment / segments;
                double spread = Math.tan(Math.toRadians(6)) * d * radial;
                Vec3 p = f.point(d).add(across.scale(spread));
                HitResult hit = GunCollision.traceBlocks(world, guard, p);
                boolean blocked = hit.getType() != HitResult.Type.MISS || hit.getLocation().distanceToSqr(p) > 1E-7;
                if (blocked) p = hit.getLocation().subtract(p.subtract(guard).normalize().scale(.007));
                if (previous != null && d >= from) {
                    double startD = Math.max(from, to * (segment - 1) / segments);
                    Vec3 start = startD > to * (segment - 1) / segments
                          ? f.point(startD).add(across.scale(Math.tan(Math.toRadians(6)) * startD * radial)) : previous;
                    int pattern = Math.floorMod(segment * 7 + strand * 11 + f.seed(), 5);
                    if (pattern < 3) {
                        double width = .015 + d * .008;
                        // Short tapered films, with a high-pressure bright vein, never continuous narrow ropes.
                        Vec3 sheetAxis = strand % 2 == 0 ? side : up;
                        liquidSheet(buffer, frame, guard, start, p, sheetAxis, width * .35, width,
                              strand % 2 == 0 ? 0xA8C849 : 0xD5E58C, fade * .38F);
                        liquidSheet(buffer, frame, guard, start.lerp(p, .5), p, across, width * .15, width * .35,
                              0xDCEBA4, fade * .48F);
                    }
                    if (pattern == 1 || pattern == 4) {
                        double size = .018 + d * .005;
                        liquidDrop(buffer, frame, guard, p, side, up, direction, size, fade * .72F);
                    }
                }
                previous = p;
                if (blocked) break;
            }
        }
    }

    private static Vec3 liquidClip(Vec3 origin, Vec3 point) {
        if (origin.distanceToSqr(point) < 1E-10) return point;
        HitResult hit = GunCollision.traceBlocks(world, origin, point);
        return hit.getType() == HitResult.Type.MISS && hit.getLocation().distanceToSqr(point) < 1E-7 ? point
              : hit.getLocation().subtract(point.subtract(origin).normalize().scale(.007));
    }

    private static void liquidSheet(BufferBuilder b, Frame f, Vec3 guard, Vec3 a, Vec3 p, Vec3 across,
                                    double startWidth, double endWidth, int rgb, float alpha) {
        // Clip all corners as well as the centre path: a wide film must not protrude through a side wall.
        Vec3 a0 = liquidClip(guard, a.subtract(across.scale(startWidth)));
        Vec3 a1 = liquidClip(guard, a.add(across.scale(startWidth)));
        Vec3 b0 = liquidClip(guard, p.subtract(across.scale(endWidth)));
        Vec3 b1 = liquidClip(guard, p.add(across.scale(endWidth)));
        vertex(b, f, a0, rgb, alpha * .3F); vertex(b, f, b0, rgb, alpha);
        vertex(b, f, b1, rgb, alpha * .6F); vertex(b, f, a1, rgb, alpha * .15F);
    }

    private static void liquidDrop(BufferBuilder b, Frame f, Vec3 guard, Vec3 p, Vec3 side, Vec3 up, Vec3 axis, double size, float alpha) {
        Vec3 a = liquidClip(guard, p.subtract(axis.scale(size * 1.7))), tip = liquidClip(guard, p.add(axis.scale(size * 2)));
        quad(b, f, a, liquidClip(guard, p.add(side.scale(size))), tip, liquidClip(guard, p.subtract(side.scale(size))), 0xCADF85, alpha);
        quad(b, f, a, liquidClip(guard, p.add(up.scale(size))), tip, liquidClip(guard, p.subtract(up.scale(size))), 0xEDF3C4, alpha * .7F);
    }

    private static void bullet(Frame frame, Flight flight, Vec3 position, Vec3 direction) {
        ItemStack tip = switch (flight.mode()) {
            case NORMAL -> ArmoryIndustryItems.NORMAL_TIP.asStack();
            case ARMOR_PIERCING -> ArmoryIndustryItems.ARMOR_PIERCING_TIP.asStack();
            default -> ArmoryIndustryItems.EXPLOSIVE_TIP.asStack();
        };
        // Approved standalone tips point along +Y. NONE preserves the mesh without GUI/held transforms or casing.
        PoseStack pose = new PoseStack();
        if (frame.hand() == null) {
            pose.mulPose(frame.matrix());
            Vec3 p = position.subtract(frame.camera());
            pose.translate(p.x, p.y, p.z);
        } else pose.mulPose(handBasis(position, frame.hand()));
        pose.mulPose(new Quaternionf().rotationTo(new Vector3f(0, 1, 0), new Vector3f((float) direction.x, (float) direction.y, (float) direction.z)));
        pose.scale(.65F, .65F, .65F);
        Minecraft.getInstance().getItemRenderer().renderStatic(tip, ItemDisplayContext.NONE, LightTexture.FULL_BRIGHT,
              OverlayTexture.NO_OVERLAY, pose, MODEL_BUFFERS, world, flight.seed());
    }

    private static Matrix4f handBasis(Vec3 point, PoseStack pose) {
        Vec3 c = WeaponMuzzleEffects.worldToModel(point, pose);
        Vec3 x = WeaponMuzzleEffects.worldToModel(point.add(1, 0, 0), pose).subtract(c);
        Vec3 y = WeaponMuzzleEffects.worldToModel(point.add(0, 1, 0), pose).subtract(c);
        Vec3 z = WeaponMuzzleEffects.worldToModel(point.add(0, 0, 1), pose).subtract(c);
        return new Matrix4f(pose.last().pose()).mul(new Matrix4f(
              (float) x.x, (float) x.y, (float) x.z, 0, (float) y.x, (float) y.y, (float) y.z, 0,
              (float) z.x, (float) z.y, (float) z.z, 0, (float) c.x, (float) c.y, (float) c.z, 1));
    }

    private static void renderContacts(Frame frame) {
        double now = now();
        for (boolean glow : new boolean[]{false, true}) {
            BufferBuilder buffer = new BufferBuilder(MEMORY, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (Contact contact : CONTACTS) {
                double age = now - contact.start();
                if (age < 0 || age > 12) continue;
                GunImpactPayload hit = contact.hit();
                Vec3 n = contact.normal(), side = side(n), up = n.cross(side);
                Vec3 p = contact.point().add(n.scale(.012));
                boolean blast = hit.mode() == GunMode.EXPLOSIVE && hit.accepted() && hit.radius() > 0;
                if (!glow && hit.material() != 3 && hit.material() != 4 && hit.material() != 5) {
                    float alpha = (float) ((1 - age / 12) * (hit.mode() == GunMode.ACID ? .30 : .36));
                    diamond(buffer, frame, p, side, up, hit.mode() == GunMode.ACID ? .18 : .065,
                          hit.mode() == GunMode.ACID ? 0x6D8C2C : 0x241F1B, alpha);
                }
                if (glow && age < 3) {
                    float fade = (float) (1 - age / 3);
                    int rgb = hit.material() == 4 ? 0xB7E6F0 : hit.material() == 5 ? 0xD4EAFF : color(hit.mode());
                    diamond(buffer, frame, p, side, up, (.035 + age * .09) * (blast ? 3 : 1), rgb, fade * .8F);
                    ring(buffer, frame, p, side, up, .07 + age * (blast ? hit.radius() * .33 : .1), .012, rgb, fade * .6F);
                    if (blast) {
                        ring(buffer, frame, p, side, n, .1 + age * hit.radius() * .33, .035, 0xFFB96D, fade * .5F);
                        diamond(buffer, frame, p, side, up, .18 + age * .2, 0xFFF2C3, fade * .9F);
                    }
                    if (age < .8 && contact.flight() != null) {
                        Flight f = contact.flight();
                        Vec3 d = p.subtract(f.origin()).normalize();
                        Vec3 tail = p.subtract(d.scale(Math.min(2.5, p.distanceTo(f.origin()))));
                        ribbon(buffer, frame, tail, p, side(d), .008, color(hit.mode()), fade * .7F);
                    }
                }
            }
            draw(buffer, glow ? GLOW : LIQUID);
        }
    }

    private static void ring(BufferBuilder b, Frame f, Vec3 p, Vec3 s, Vec3 u, double radius, double width, int rgb, float a) {
        for (int i = 0; i < 20; i++) {
            double t = i * Math.PI / 10, next = (i + 1) * Math.PI / 10;
            Vec3 d0 = s.scale(Math.cos(t)).add(u.scale(Math.sin(t))), d1 = s.scale(Math.cos(next)).add(u.scale(Math.sin(next)));
            quad(b, f, p.add(d0.scale(radius - width)), p.add(d1.scale(radius - width)),
                  p.add(d1.scale(radius + width)), p.add(d0.scale(radius + width)), rgb, a);
        }
    }
    private static void diamond(BufferBuilder b, Frame f, Vec3 p, Vec3 s, Vec3 u, double size, int rgb, float a) {
        Vec3 a0 = p.add(s.scale(size)), a1 = p.add(u.scale(size)), a2 = p.subtract(s.scale(size)), a3 = p.subtract(u.scale(size));
        triangle(b, f, p, a0, a1, rgb, a); triangle(b, f, p, a1, a2, rgb, a);
        triangle(b, f, p, a2, a3, rgb, a); triangle(b, f, p, a3, a0, rgb, a);
    }
    private static void triangle(BufferBuilder b, Frame f, Vec3 p, Vec3 a0, Vec3 a1, int rgb, float a) {
        vertex(b, f, p, rgb, a); vertex(b, f, a0, rgb, 0); vertex(b, f, a1, rgb, 0); vertex(b, f, a1, rgb, 0);
    }
    private static void ribbon(BufferBuilder b, Frame f, Vec3 from, Vec3 to, Vec3 across, double width, int rgb, float a) {
        Vec3 s = across.scale(width);
        vertex(b, f, from.subtract(s), rgb, a * .08F); vertex(b, f, to.subtract(s), rgb, a);
        vertex(b, f, to.add(s), rgb, a); vertex(b, f, from.add(s), rgb, a * .08F);
    }
    private static void quad(BufferBuilder b, Frame f, Vec3 a, Vec3 c, Vec3 d, Vec3 e, int rgb, float alpha) {
        vertex(b, f, a, rgb, alpha); vertex(b, f, c, rgb, alpha); vertex(b, f, d, rgb, alpha); vertex(b, f, e, rgb, alpha);
    }
    private static void vertex(BufferBuilder b, Frame f, Vec3 p, int rgb, float alpha) {
        Vec3 projected = f.project(p);
        b.addVertex(f.matrix(), (float) projected.x, (float) projected.y, (float) projected.z)
              .setColor(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (Mth.clamp(alpha, 0, 1) * 255));
    }
    private static void draw(BufferBuilder buffer, RenderType type) {
        MeshData mesh = buffer.build();
        if (mesh == null) { MEMORY.clear(); return; }
        try { type.setupRenderState(); BufferUploader.drawWithShader(mesh); }
        finally { type.clearRenderState(); MEMORY.clear(); }
    }
    private static Vec3 side(Vec3 direction) {
        Vec3 s = direction.cross(new Vec3(0, 1, 0));
        return (s.lengthSqr() < 1E-6 ? direction.cross(new Vec3(1, 0, 0)) : s).normalize();
    }
    private static int color(GunMode mode) {
        return switch (mode) { case LASER -> 0xFF7455; case RADIATION -> 0xBC8EFF; case NORMAL -> 0xFFE6A2;
            case ARMOR_PIERCING -> 0xB2F4FF; case EXPLOSIVE -> 0xFFAA53; case ACID -> 0xC4DF6D; };
    }
    private static double now() {
        Minecraft mc = Minecraft.getInstance();
        return mc.level == null ? 0 : mc.level.getGameTime() + mc.getTimer().getGameTimeDeltaPartialTick(false);
    }
    private static void trim(Map<?, ?> map, int max) { while (map.size() > max) map.remove(map.keySet().iterator().next()); }
    private static void syncWorld(ClientLevel level) { if (world != level) { clear(); world = level; } }
    public static void clear() {
        if (world != null) STREAMS.forEach((uuid, heartbeat) -> GunSounds.streamLoop(world, uuid, heartbeat.origin(), false));
        FLIGHTS.clear(); CONTACTS.clear(); SEEN_SHOTS.clear(); SEEN_HITS.clear(); STREAMS.clear(); PROJECTILES.clear(); world = null;
        MEMORY.clear(); MODEL_MEMORY.clear();
    }

    /** shotId is server/NBT-only on gameplay entities; entity-id attribution always comes from the S2C snapshot. */
    public static boolean ownsProjectile(int entityId) {
        return PROJECTILES.containsKey(entityId);
    }
}
