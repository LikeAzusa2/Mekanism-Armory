package dev.likeazusa2.mekanismarmory.common.combat;

import com.google.common.collect.MapMaker;
import java.util.Map;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * Shared combat baseline for units that compare a hit against the health a target had when its fight started.
 *
 * <p>{@link #initialMaxHealth(LivingEntity)} returns the maximum health the target had at its first valid combat hit of the
 * current fight, so a unit that shaves maximum health off (for example the Nuclear Damage Unit) can never be fed with an
 * already reduced maximum health and therefore can never escalate its own effect. The baseline is taken once and refreshed by
 * every further combat hit; after {@value #RESET_TICKS} ticks without a combat hit the fight is over and the next hit takes a
 * fresh baseline. A changed dimension also ends the fight immediately.
 *
 * <p>Weak identity keys keep separate entities independent even if their numeric IDs are reused. Access only the
 * requested entity: a blast with N victims must not walk N active fights for each victim. Expiry is checked against the
 * target's own tick count. The baseline survives the killing hit; leaving the level explicitly ends it.
 */
public final class CombatTargetState {

    /**
     * Number of ticks without a combat hit after which the recorded baseline of a target is dropped.
     */
    public static final int RESET_TICKS = 200;

    private static final Map<LivingEntity, Tracked> TRACKED = new MapMaker().weakKeys().makeMap();

    private CombatTargetState() {
    }

    /**
     * Returns the initial maximum health of the current fight of this target and registers or refreshes the fight.
     *
     * <p>This must be called once per valid primary hit before any unit changes the maximum health of the target. The first
     * call of a fight records the current maximum health; every later call of the same fight returns that recorded value and
     * restarts the 200 tick inactivity window. When the fight expired, the target changed dimension or was removed, a new
     * baseline is recorded from the current maximum health.
     *
     * @param target living target of a valid combat hit
     *
     * @return maximum health at the start of the current fight
     */
    public static double initialMaxHealth(LivingEntity target) {
        synchronized (TRACKED) {
            Tracked tracked = current(target);
            if (tracked != null) {
                tracked.lastCombatTick = target.tickCount;
                return tracked.initialMaxHealth;
            }
            double baseline = target.getMaxHealth();
            if (!target.isRemoved()) {
                TRACKED.put(target, new Tracked(target.level().dimension(), baseline, target.tickCount));
            }
            return baseline;
        }
    }

    /** Pricing a possible bystander hit must neither register it nor extend its inactivity window. */
    static double previewMaxHealth(LivingEntity target) {
        synchronized (TRACKED) {
            Tracked tracked = current(target);
            return tracked == null ? target.getMaxHealth() : tracked.initialMaxHealth;
        }
    }

    /** The pre-hit maximum is authoritative even if a damage callback changed it before returning. */
    static void confirmHit(LivingEntity target, double baseline) {
        synchronized (TRACKED) {
            if (target.isRemoved()) return;
            Tracked tracked = current(target);
            if (tracked == null) TRACKED.put(target, new Tracked(target.level().dimension(), baseline, target.tickCount));
            else tracked.lastCombatTick = target.tickCount;
        }
    }

    @Nullable
    private static Tracked current(LivingEntity target) {
        Tracked tracked = TRACKED.get(target);
        if (tracked != null && (target.isRemoved() || tracked.dimension != target.level().dimension()
              || expired(tracked, target.tickCount))) {
            TRACKED.remove(target);
            return null;
        }
        return tracked;
    }

    /**
     * Returns the recorded baseline of this target without registering or refreshing a fight.
     *
     * @param target living target
     *
     * @return the recorded baseline, or {@code null} if this target has no live fight
     */
    @Nullable
    public static Double recordedMaxHealth(LivingEntity target) {
        synchronized (TRACKED) {
            Tracked tracked = current(target);
            return tracked == null ? null : tracked.initialMaxHealth;
        }
    }

    /**
     * Drops the fight of this target, if any.
     *
     * @param target living target
     */
    public static void forget(LivingEntity target) {
        synchronized (TRACKED) {
            TRACKED.remove(target);
        }
    }

    /**
     * Drops every recorded fight. Only used by tests and by a server shutdown.
     */
    public static void clear() {
        synchronized (TRACKED) {
            TRACKED.clear();
        }
    }

    private static boolean expired(Tracked tracked, long now) {
        long elapsed = now - tracked.lastCombatTick;
        //A negative elapsed value means the entity clock went backwards (reload), which invalidates the fight as well.
        //Exactly RESET_TICKS ticks without a combat hit already ends the fight, so the boundary is inclusive.
        return elapsed < 0L || elapsed >= RESET_TICKS;
    }

    private static final class Tracked {
        private final ResourceKey<Level> dimension;
        private final double initialMaxHealth;
        private long lastCombatTick;

        private Tracked(ResourceKey<Level> dimension, double initialMaxHealth, long lastCombatTick) {
            this.dimension = dimension;
            this.initialMaxHealth = initialMaxHealth;
            this.lastCombatTick = lastCombatTick;
        }
    }
}
