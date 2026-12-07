package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import org.jetbrains.annotations.Nullable;

/** Each prepaid two-tick volume keeps its own origin/direction; turning never bends liquid already emitted. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class GunAcidStream {
    public static final double FRONT_SPEED = 4;
    public static final double HALF_ANGLE = Math.toRadians(6);
    public static final double NOZZLE_RADIUS = 0.045;
    private static final double SLOPE = Math.tan(HALF_ANGLE);
    private static final WeakHashMap<ServerLevel, List<Pulse>> ACTIVE = new WeakHashMap<>();
    private GunAcidStream() {}

    /** A veto before the volume joins the world is a genuine unlaunched shot and is refunded by GunActions. */
    public static boolean emit(ServerPlayer shooter, GunShotSpec spec, Vec3 origin, Vec3 direction, long shotId) {
        if (!(shooter.level() instanceof ServerLevel level) || spec.mode() != GunMode.ACID) return false;
        PulseEvent event = new PulseEvent(shooter, spec, origin, direction);
        if (NeoForge.EVENT_BUS.post(event).isCanceled()) return false;
        ACTIVE.computeIfAbsent(level, ignored -> new ArrayList<>())
              .add(new Pulse(shooter, spec, origin, direction.normalize(), shotId));
        return true;
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        List<Pulse> pulses = ACTIVE.get(level);
        if (pulses == null) return;
        //An event handler may emit a new volume while a hit is being processed; it belongs to the next sweep.
        List<Pulse> current = new ArrayList<>(pulses);
        for (Pulse pulse : current) {
            if (pulse.advance(level)) pulses.remove(pulse);
        }
        if (pulses.isEmpty()) ACTIVE.remove(level);
    }

    @SubscribeEvent public static void unload(LevelEvent.Unload event) { ACTIVE.remove(event.getLevel()); }
    @SubscribeEvent public static void stop(ServerStoppingEvent event) { ACTIVE.clear(); }

    public static final class PulseEvent extends Event implements ICancellableEvent {
        private final ServerPlayer shooter;
        private final GunShotSpec spec;
        private final Vec3 origin;
        private final Vec3 direction;
        private PulseEvent(ServerPlayer shooter, GunShotSpec spec, Vec3 origin, Vec3 direction) {
            this.shooter = shooter; this.spec = spec; this.origin = origin; this.direction = direction;
        }
        public ServerPlayer getShooter() { return shooter; }
        public GunShotSpec getSpec() { return spec; }
        public Vec3 getOrigin() { return origin; }
        public Vec3 getDirection() { return direction; }
    }

    private static final class Pulse {
        final ServerPlayer shooter;
        final UUID shooterId;
        final GunShotSpec spec;
        final Vec3 origin;
        final Vec3 direction;
        final long id;
        final Set<UUID> touched = new HashSet<>();
        double front;
        boolean wallAnnounced;
        Pulse(ServerPlayer shooter, GunShotSpec spec, Vec3 origin, Vec3 direction, long id) {
            this.shooter = shooter; this.shooterId = shooter.getUUID(); this.spec = spec;
            this.origin = origin; this.direction = direction; this.id = id;
        }

        boolean advance(ServerLevel level) {
            double previous = front;
            front = Math.min(spec.range(), front + FRONT_SPEED);
            Vec3 end = origin.add(direction.scale(front));
            double spread = NOZZLE_RADIUS + SLOPE * front;
            AABB search = new AABB(origin.add(direction.scale(previous)), end).inflate(spread + 0.1);
            List<Entity> candidates = new ArrayList<>(level.getEntities(shooter, search, e ->
                  GunDamage.canHit(shooter, e) && GunCollision.root(e) instanceof LivingEntity));
            for (PartEntity<?> part : level.getPartEntities()) {
                if (part.getBoundingBox().intersects(search) && GunDamage.canHit(shooter, part)) candidates.add(part);
            }
            candidates.sort(Comparator.comparingDouble(e -> e.getBoundingBox().getCenter().subtract(origin).dot(direction)));
            for (Entity target : candidates) {
                Entity root = GunCollision.root(target);
                if (!(root instanceof LivingEntity living) || touched.contains(root.getUUID())) continue;
                Contact contact = contact(level, target, previous, front, root, shooter);
                if (contact == null) continue;
                target = contact.target();
                Vec3 point = contact.point();
                touched.add(root.getUUID());
                var source = GunDamage.acidStreamSource(level, shooter, origin);
                boolean accepted = source != null && !(spec.damage() == 0 && living.isDamageSourceBlocked(source))
                      && GunDamage.hurt(target, source, spec.damage(), 0);
                if (accepted && living.isAlive()) {
                    GunCorrosion.apply(living, spec.corrosion(), spec.burnDamagePerSecond(), shooter, origin, target);
                }
                GunImpact.send(level, id, shooterId, GunMode.ACID, new EntityHitResult(target, point), direction, accepted, 0);
            }
            if (!wallAnnounced) {
                HitResult wall = GunCollision.traceBlocks(level, origin, end);
                if (wall.getType() != HitResult.Type.MISS) {
                    wallAnnounced = true;
                    GunImpact.send(level, id, shooterId, GunMode.ACID, wall, direction, true, 0);
                }
            }
            return front >= spec.range();
        }

        /** Finds the first visible wetted surface among deterministic samples on the target's actual box. */
        @Nullable Contact contact(ServerLevel level, Entity candidate, double previous, double next, Entity root,
              ServerPlayer shooter) {
            AABB box = candidate.getBoundingBox();
            Vec3 center = box.getCenter();
            double projection = center.subtract(origin).dot(direction);
            double extent = Math.abs(direction.x) * box.getXsize() / 2 + Math.abs(direction.y) * box.getYsize() / 2
                  + Math.abs(direction.z) * box.getZsize() / 2;
            double from = Math.max(0, Math.max(previous - 0.02, projection - extent));
            double to = Math.min(next, projection + extent);
            if (from > to) return null;

            Contact axial = tryAxialContact(level, candidate, box, from, to, root, shooter);
            if (axial != null) return axial;

            //Only build the broader surface sample when every close-to-axis contact is blocked.
            List<Vec3> points = new ArrayList<>();
            int xSteps = Math.max(1, Math.min(16, (int) Math.ceil(box.getXsize() / 0.08)));
            int ySteps = Math.max(1, Math.min(16, (int) Math.ceil(box.getYsize() / 0.08)));
            int zSteps = Math.max(1, Math.min(16, (int) Math.ceil(box.getZsize() / 0.08)));
            for (int yi = 0; yi <= ySteps; yi++) {
                double y = box.minY + box.getYsize() * yi / ySteps;
                for (int zi = 0; zi <= zSteps; zi++) {
                    double z = box.minZ + box.getZsize() * zi / zSteps;
                    addIfWetted(points, box, new Vec3(box.minX, y, z), previous, next);
                    addIfWetted(points, box, new Vec3(box.maxX, y, z), previous, next);
                }
            }
            for (int xi = 0; xi <= xSteps; xi++) {
                double x = box.minX + box.getXsize() * xi / xSteps;
                for (int zi = 0; zi <= zSteps; zi++) {
                    double z = box.minZ + box.getZsize() * zi / zSteps;
                    addIfWetted(points, box, new Vec3(x, box.minY, z), previous, next);
                    addIfWetted(points, box, new Vec3(x, box.maxY, z), previous, next);
                }
            }
            for (int xi = 0; xi <= xSteps; xi++) {
                double x = box.minX + box.getXsize() * xi / xSteps;
                for (int yi = 0; yi <= ySteps; yi++) {
                    double y = box.minY + box.getYsize() * yi / ySteps;
                    addIfWetted(points, box, new Vec3(x, y, box.minZ), previous, next);
                    addIfWetted(points, box, new Vec3(x, y, box.maxZ), previous, next);
                }
            }

            points.sort(Comparator.comparingDouble(point -> point.distanceToSqr(origin)));
            for (Vec3 point : points) {
                Contact visible = visibleContact(level, candidate, point, root, shooter);
                if (visible != null) return visible;
            }
            return null;
        }

        /**
         * Try the wetted surface nearest the cone axis first. This is the common unobstructed path, so it deliberately
         * avoids allocating, deduplicating, or sorting a surface sample list.
         */
        @Nullable private Contact tryAxialContact(ServerLevel level, Entity candidate, AABB box, double from, double to,
              Entity root, ServerPlayer shooter) {
            int axialSteps = Math.max(1, (int) Math.ceil((to - from) / 0.08));
            for (int i = 0; i <= axialSteps; i++) {
                double t = from + (to - from) * i / axialSteps;
                Vec3 axis = origin.add(direction.scale(t));
                Vec3 point = new Vec3(Math.clamp(axis.x, box.minX, box.maxX),
                      Math.clamp(axis.y, box.minY, box.maxY), Math.clamp(axis.z, box.minZ, box.maxZ));
                if (!isSurface(box, point) || !isWetted(point, t)) continue;
                Contact visible = visibleContact(level, candidate, point, root, shooter);
                if (visible != null) return visible;
            }
            return null;
        }

        @Nullable private Contact visibleContact(ServerLevel level, Entity candidate, Vec3 point, Entity root,
              ServerPlayer shooter) {
            Vec3 radial = point.subtract(origin).normalize();
            Vec3 rayEnd = point.add(radial.scale(0.02));
            HitResult obstruction = GunCollision.trace(level, origin, rayEnd, shooter, 0.01);
            if (obstruction instanceof EntityHitResult entityHit) {
                if (GunCollision.root(entityHit.getEntity()) != root) return null;
                return new Contact(entityHit.getEntity(), entityHit.getLocation());
            }
            return obstruction.getType() == HitResult.Type.MISS
                  && obstruction.getLocation().distanceToSqr(rayEnd) <= 1.0E-8 ? new Contact(candidate, point) : null;
        }

        private void addIfWetted(List<Vec3> points, AABB box, Vec3 point, double previous, double next) {
            double axial = point.subtract(origin).dot(direction);
            if (axial < Math.max(0, previous - 0.02) || axial > next) return;
            if (isSurface(box, point) && isWetted(point, axial)) addUnique(points, point);
        }

        private boolean isWetted(Vec3 point, double axial) {
            if (axial < 0 || !Double.isFinite(axial)) return false;
            Vec3 axis = origin.add(direction.scale(axial));
            double radius = NOZZLE_RADIUS + SLOPE * axial;
            return point.distanceToSqr(axis) <= radius * radius + 1.0E-8;
        }

        private static boolean isSurface(AABB box, Vec3 point) {
            double epsilon = 1.0E-7;
            return Math.abs(point.x - box.minX) <= epsilon || Math.abs(point.x - box.maxX) <= epsilon
                  || Math.abs(point.y - box.minY) <= epsilon || Math.abs(point.y - box.maxY) <= epsilon
                  || Math.abs(point.z - box.minZ) <= epsilon || Math.abs(point.z - box.maxZ) <= epsilon;
        }

        private static void addUnique(List<Vec3> points, Vec3 point) {
            for (Vec3 existing : points) if (existing.distanceToSqr(point) < 1.0E-8) return;
            points.add(point);
        }
    }

    private record Contact(Entity target, Vec3 point) {}
}
