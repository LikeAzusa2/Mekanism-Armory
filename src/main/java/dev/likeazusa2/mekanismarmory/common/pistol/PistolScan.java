package dev.likeazusa2.mekanismarmory.common.pistol;

import dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.module.PistolModule;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Server-only selection. Retain stable slots before spending the remaining visibility checks. */
public final class PistolScan {
    public static final int BASE_SLOTS = 3;
    public static final int MAX_SLOTS = 6;
    public static final int SLOT_MASK = (1 << MAX_SLOTS) - 1;
    public static final int INTERVAL = 4;
    public static final int LOCK_TICKS = 8;
    public static final int RANGE = 32;
    public static final int HALF_ANGLE = 18;
    public static final int MAX_CHECKS = 6;
    public static final int LOST = -1;

    private static final Comparator<Candidate> PRIORITY = Comparator.comparingDouble(Candidate::alignment).reversed()
          .thenComparingDouble(Candidate::distance).thenComparingInt(c -> c.entity.getId());
    private final Mark[] marks = new Mark[MAX_SLOTS];
    private int limit = BASE_SLOTS;
    private int examined;
    private int checks;
    private int probeAfter;
    private boolean probing;

    public record Filters(boolean hostile, boolean neutral, boolean friendly) {
        private static final Filters DEFAULT = new Filters(true, false, false);

        public static Filters of(ServerPlayer player) {
            var installed = ArmoryOmegaModules.installed(player, Kind.FIRE_CONTROL_SERVO);
            if (installed == null || !installed.isEnabled()) return DEFAULT;
            var servo = installed.getCustomInstance();
            return new Filters(servo.flag("target_hostile"), servo.flag("target_neutral"), servo.flag("target_friendly"));
        }

        public boolean any() {
            return hostile || neutral || friendly;
        }

        public boolean allows(ServerPlayer player, LivingEntity entity) {
            return legal(player, entity) && switch (QuantumJudgmentCombat.classify(entity)) {
                case HOSTILE -> hostile;
                case NEUTRAL -> neutral;
                case FRIENDLY -> friendly;
            };
        }
    }

    public static boolean legal(ServerPlayer player, LivingEntity entity) {
        return !(entity instanceof Player) && !entity.isSpectator() && !entity.isInvulnerable()
              && entity.level() == player.level() && entity.isAddedToLevel()
              && !(entity instanceof OwnableEntity pet && pet.getOwnerUUID() != null)
              && QuantumJudgmentCombat.isLegalTarget(player, entity);
    }

    public static Vec3 center(LivingEntity entity) {
        return entity instanceof EnderDragon dragon ? dragon.head.getBoundingBox().getCenter() : entity.getBoundingBox().getCenter();
    }

    private record Candidate(LivingEntity entity, double alignment, double distance) {
    }

    private static final class Mark {
        final LivingEntity entity;
        long since;
        long lost = -1;
        boolean ready;

        Mark(LivingEntity entity, long now) {
            this.entity = entity;
            since = now;
        }
    }

    private static @Nullable Candidate candidate(LivingEntity entity, Vec3 eye, Vec3 look, double cosine) {
        Vec3 delta = center(entity).subtract(eye);
        double d2 = delta.lengthSqr();
        if (d2 < 1E-8 || d2 > RANGE * RANGE) return null;
        double alignment = delta.dot(look) / Math.sqrt(d2);
        if (!Double.isFinite(alignment) || alignment < cosine) return null;
        return new Candidate(entity, alignment, d2);
    }

    private static boolean selectable(ServerPlayer player, LivingEntity entity, Filters filters) {
        return !entity.isInvisibleTo(player) && filters.allows(player, entity);
    }

    public static boolean visible(Player player, LivingEntity entity) {
        Vec3 point = center(entity);
        HitResult hit = GunCollision.traceBlocks(player.level(), player.getEyePosition(), point);
        return hit.getType() == HitResult.Type.MISS && hit.getLocation().distanceToSqr(point) < 1E-8;
    }

    public static boolean canRelease(ServerPlayer player, LivingEntity entity) {
        return candidate(entity, player.getEyePosition(), player.getViewVector(1),
              Math.cos(Math.toRadians(HALF_ANGLE + PistolModule.extraDegrees(player.getMainHandItem())))) != null
              && selectable(player, entity, Filters.of(player)) && visible(player, entity);
    }

    int limit() { return limit; }

    void setLimit(int slots) {
        if (slots < BASE_SLOTS || slots > MAX_SLOTS) throw new IllegalArgumentException("Invalid SP01 target limit");
        if (slots < limit) Arrays.fill(marks, slots, limit, null);
        limit = slots;
    }

    public void update(ServerPlayer player, long now, Filters filters) {
        setLimit(PistolModule.targetLimit(player.getMainHandItem()));
        update(player, now, filters, PistolModule.ticksSaved(player.getMainHandItem()), PistolModule.extraDegrees(player.getMainHandItem()));
    }

    boolean hasVisibleTarget() {
        for (Mark mark : marks) if (mark != null && mark.lost < 0) return true;
        return false;
    }

    void update(ServerPlayer player, long now, Filters filters, int saved, int extra) {
        double cosine = Math.cos(Math.toRadians(HALF_ANGLE + extra));
        checks = examined = 0;
        Vec3 eye = player.getEyePosition(), look = player.getViewVector(1);
        for (int i = 0; i < limit; i++) {
            Mark m = marks[i];
            if (m == null) continue;
            if (candidate(m.entity, eye, look, cosine) != null
                  && selectable(player, m.entity, filters) && test(player, m.entity)) {
                if (m.lost >= 0 && !m.ready) m.since = now;
                m.lost = -1;
                m.ready |= now - m.since >= LOCK_TICKS - saved;
            } else if (m.lost >= 0 && now - m.lost >= INTERVAL || !m.entity.isAlive() || m.entity.level() != player.level()) {
                marks[i] = null;
            } else if (m.lost < 0) {
                m.lost = now;
            }
        }
        int free = firstFree();
        if (free == limit) {
            probing = false;
            return;
        }
        int budget = MAX_CHECKS - checks;
        if (budget == 0) return;
        // Only after exhausting a scan, reserve one ray for the remaining candidates in ID order.
        // A moving crowd cannot reorder this sweep just by changing its distance from the reticle.
        boolean overflow = false;
        Candidate probe = null;
        List<Candidate> best = new ArrayList<>(budget);
        // getEntitiesOfClass visits roots once. Multipart child hitboxes never compete for a second slot.
        for (LivingEntity entity : player.level().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(RANGE))) {
            examined++;
            if (contains(entity)) continue;
            Candidate c = candidate(entity, eye, look, cosine);
            if (c == null) continue;
            // Once an eligible overflow has been seen, a lower priority candidate can matter
            // only if it can win the rotating probe. Neither cutoff gets looser during this pass.
            if (overflow && PRIORITY.compare(c, best.getLast()) >= 0
                  && (!probing || entity.getId() <= probeAfter || probe != null && entity.getId() >= probe.entity.getId())) {
                continue;
            }
            if (!selectable(player, entity, filters)) continue;
            int insert = best.size();
            while (insert > 0 && PRIORITY.compare(c, best.get(insert - 1)) < 0) insert--;
            if (insert < budget) {
                Candidate displaced = best.size() == budget ? best.removeLast() : null;
                best.add(insert, c);
                if (displaced == null) continue;
                c = displaced;
            }
            overflow = true;
            if (probing && c.entity.getId() > probeAfter && (probe == null || c.entity.getId() < probe.entity.getId())) {
                probe = c;
            }
        }
        if (probe != null) best.set(budget - 1, probe);
        for (Candidate c : best) {
            if (test(player, c.entity)) {
                marks[free] = new Mark(c.entity, now);
                free = firstFree();
                if (free == limit) break;
            }
        }
        probeAfter = probe == null ? Integer.MIN_VALUE : probe.entity.getId();
        probing = overflow && free < limit;
    }

    private boolean test(ServerPlayer player, LivingEntity target) {
        checks++;
        return visible(player, target);
    }

    private boolean contains(LivingEntity entity) {
        for (Mark mark : marks) if (mark != null && mark.entity == entity) return true;
        return false;
    }

    private int firstFree() {
        for (int i = 0; i < limit; i++) if (marks[i] == null) return i;
        return limit;
    }

    public int examined() { return examined; }
    public int checks() { return checks; }
    public boolean ready(int i) { return marks[i] != null && marks[i].ready; }
    public boolean lost(int i) { return marks[i] != null && marks[i].lost >= 0; }
    public @Nullable LivingEntity target(int i) { return marks[i] == null ? null : marks[i].entity; }
    public int progress(int i, long now) {
        Mark mark = marks[i];
        if (mark == null || mark.lost >= 0) return LOST;
        return mark.ready ? LOCK_TICKS : (int) Math.clamp(now - mark.since, 0, LOCK_TICKS - 1);
    }

    public void clear(int i) { marks[i] = null; }
    public void clear() {
        Arrays.fill(marks, null);
        probing = false;
    }
}
