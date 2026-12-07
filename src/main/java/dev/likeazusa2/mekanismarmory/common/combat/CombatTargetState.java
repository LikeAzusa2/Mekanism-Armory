package dev.likeazusa2.mekanismarmory.common.combat;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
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
 * <p>The storage never keeps an entity alive: every entry holds a weak reference, and dead, removed, cross-dimension and
 * expired entries are purged on access. There is deliberately no arbitrary count limit: every target that is still in a live
 * fight keeps its own baseline, so a large fight with more than {@code 64} simultaneous valid targets can never evict a
 * still-fighting target and feed its already reduced maximum health back into a unit. The list is only ever used from the
 * server thread that processes combat, and is synchronized so a re-entrant combat handler cannot corrupt it.
 */
public final class CombatTargetState {

    /**
     * Number of ticks without a combat hit after which the recorded baseline of a target is dropped.
     */
    public static final int RESET_TICKS = 200;

    private static final List<Tracked> TRACKED = new ArrayList<>();
    private static final Object LOCK = new Object();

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
        ResourceKey<Level> dimension = target.level().dimension();
        long now = target.tickCount;
        synchronized (LOCK) {
            //A target that just died still keeps its baseline for the killing hit; only foreign entries are purged eagerly.
            for (Iterator<Tracked> iterator = TRACKED.iterator(); iterator.hasNext(); ) {
                Tracked tracked = iterator.next();
                LivingEntity entity = tracked.entity.get();
                if (entity == null || entity.isRemoved()) {
                    iterator.remove();
                    continue;
                }
                if (entity != target && (entity.isDeadOrDying() || expired(tracked, entity.tickCount))) {
                    iterator.remove();
                }
            }
            for (Iterator<Tracked> iterator = TRACKED.iterator(); iterator.hasNext(); ) {
                Tracked tracked = iterator.next();
                if (tracked.entity.get() != target) {
                    continue;
                }
                if (tracked.dimension != dimension || expired(tracked, now)) {
                    //A different dimension or an expired fight starts a new baseline instead of inheriting the old one
                    iterator.remove();
                    break;
                }
                tracked.lastCombatTick = now;
                return tracked.initialMaxHealth;
            }
            double baseline = target.getMaxHealth();
            TRACKED.add(new Tracked(target, dimension, baseline, now));
            return baseline;
        }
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
        synchronized (LOCK) {
            for (Tracked tracked : TRACKED) {
                if (tracked.entity.get() == target && tracked.dimension == target.level().dimension() && !expired(tracked, target.tickCount)) {
                    return tracked.initialMaxHealth;
                }
            }
            return null;
        }
    }

    /**
     * Drops the fight of this target, if any.
     *
     * @param target living target
     */
    public static void forget(LivingEntity target) {
        synchronized (LOCK) {
            TRACKED.removeIf(tracked -> tracked.entity.get() == target || tracked.entity.get() == null);
        }
    }

    /**
     * Drops every recorded fight. Only used by tests and by a server shutdown.
     */
    public static void clear() {
        synchronized (LOCK) {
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
        private final WeakReference<LivingEntity> entity;
        private final ResourceKey<Level> dimension;
        private final double initialMaxHealth;
        private long lastCombatTick;

        private Tracked(LivingEntity entity, ResourceKey<Level> dimension, double initialMaxHealth, long lastCombatTick) {
            this.entity = new WeakReference<>(entity);
            this.dimension = dimension;
            this.initialMaxHealth = initialMaxHealth;
            this.lastCombatTick = lastCombatTick;
        }
    }
}
