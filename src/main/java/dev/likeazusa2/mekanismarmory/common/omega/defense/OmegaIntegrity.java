package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.mixin.OmegaEntityAccessor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * Observed, finite continuity of relevant live wearers. This is not a resurrection snapshot: every allowed or unaffordable
 * write replaces the baseline immediately. There is no clock window, stored energy balance or search of the world's entities.
 * Raw writes are judged when the native value is read or the wearer next ticks; independent observed attempts pay separately.
 */
public final class OmegaIntegrity {
    // State lives on its wearer. Reading a bare mob's health must not lock or mutate a shared map.
    private static volatile Object session = new Object();

    private OmegaIntegrity() {}

    // Only server-side entities own continuity observations, including in an integrated client.
    private static boolean serverSide(LivingEntity entity) {
        return entity != null && entity.level() != null && !entity.level().isClientSide();
    }

    public static boolean relevant(LivingEntity entity) {
        if (!serverSide(entity)
              || !((OmegaLivingAccess) entity).armory$integrityReady()) return false;
        //LivingEntity finishes construction before Player's inventory field initializers run.
        if (entity instanceof Player player && player.getInventory() == null) return false;
        if (OmegaDefense.hasAnyOmegaPiece(entity)) return true;
        // The native DataItem setter can be the only operation between removal and re-equipping.
        // Its unprotected value must become the starting point of the next equipment session.
        OmegaLivingAccess wearer = (OmegaLivingAccess) entity;
        if (wearer.armory$integrityState() != null) wearer.armory$integrityState(null);
        return false;
    }

    private static State current(LivingEntity entity) {
        State state = ((OmegaLivingAccess) entity).armory$integrityState();
        return state != null && state.sessionId == session ? state : null;
    }

    private static State stateOf(LivingEntity entity) {
        State state = current(entity);
        if (state == null) {
            state = new State();
            ((OmegaLivingAccess) entity).armory$integrityState(state);
        }
        return state;
    }

    public static void acceptHealth(LivingEntity entity, float actual) {
        if (!relevant(entity)) return;
        State state = stateOf(entity);
        state.health = actual;
        state.healthKnown = true;
        if (!(actual > 0) || !Float.isFinite(actual)) state.alive = false;
    }

    /** Called only with the real value obtained from the health slot, not a guessed getter return. */
    public static float observeHealth(LivingEntity entity, float actual) {
        if (!serverSide(entity)) return actual;
        State state = stateOf(entity);
        if (state.healthBusy) return actual;
        state.healthBusy = true;
        try {
            if (state.healthKnown && Float.isFinite(state.health) && state.health > 0
                  && Float.floatToIntBits(actual) != Float.floatToIntBits(state.health)
                  && !OmegaDefense.healthWriteBypassed(entity)) {
                var decision = OmegaDefense.handleHealthChange(entity, actual, state.health);
                actual = decision.prevented() ? entity.getHealth() : decision.requested();
            }
            state.health = actual;
            state.healthKnown = true;
            if (!(actual > 0) || !Float.isFinite(actual)) state.alive = false;
            return actual;
        } finally { state.healthBusy = false; }
    }

    /** Reconcile only the queried wearer's three continuity scalars, before native status checks consume them. */
    public static void reconcile(LivingEntity entity) {
        if (!relevant(entity)) return;
        State state = stateOf(entity);
        if (state.statusBusy || state.healthBusy) return;
        state.statusBusy = true;
        OmegaLivingAccess living = (OmegaLivingAccess) entity;
        OmegaEntityAccessor raw = (OmegaEntityAccessor) entity;
        Entity.RemovalReason pendingReason = raw.armory$rawRemovalReason();
        boolean pendingDeath = living.armory$rawDead() || living.armory$rawDeathTime() > 0;
        OmegaDefense.HitScope transaction = state.alive && (pendingDeath || destructive(pendingReason))
              ? OmegaDefense.joinObservedFrame(entity, state.health) : null;
        try {
            float health = entity.getHealth();
            Entity.RemovalReason reason = raw.armory$rawRemovalReason();
            boolean death = living.armory$rawDead() || living.armory$rawDeathTime() > 0;
            if (!state.statusKnown || OmegaDefense.lifecycleWrite(entity) || OmegaRemovalGuard.allowed(entity)) {
                acceptStatus(state, health, death, reason);
                return;
            }
            //An accepted death, failed payment or non-destructive teardown cannot be resurrected by a later refill.
            if (state.alive && health > 0 && Float.isFinite(health)
                  && ((death && !state.death) || (destructive(reason) && reason != state.reason))) {
                try (var scope = OmegaDefense.joinFrame(entity)) {
                    if (death && !state.death && OmegaDefense.preventDeath(entity, null)) {
                        living.armory$rawDead(false);
                        living.armory$rawDeathTime(0);
                        death = false;
                    }
                    if (destructive(reason) && reason != state.reason && OmegaDefense.preventRemoval(entity)) {
                        raw.armory$rawRemovalReason(null);
                        reason = null;
                    }
                }
            }
            acceptStatus(state, health, death, reason);
        } finally {
            if (transaction != null) transaction.close();
            state.statusBusy = false;
        }
    }

    /** A callback may already have had removalReason raw-written: price it once, then clear that same pending mark. */
    static boolean preventRemoval(LivingEntity entity) {
        if (!relevant(entity)) return false;
        State state = stateOf(entity);
        boolean wasBusy = state.statusBusy;
        state.statusBusy = true;
        try {
            if (state.statusKnown && !state.alive) return false;
            boolean saved = OmegaDefense.preventRemoval(entity);
            if (saved) {
                OmegaEntityAccessor raw = (OmegaEntityAccessor) entity;
                if (destructive(raw.armory$rawRemovalReason())) raw.armory$rawRemovalReason(null);
            }
            return saved;
        } finally { state.statusBusy = wasBusy; }
    }

    public static void acceptedDeath(LivingEntity entity) {
        if (!serverSide(entity)) return;
        State state = current(entity);
        if (state != null && ((OmegaLivingAccess) entity).armory$rawDead()) {
            state.death = true;
            state.alive = false;
        }
    }

    static void acceptedRemoval(LivingEntity entity) {
        if (!serverSide(entity)) return;
        State state = current(entity);
        if (state != null) {
            state.alive = false;
            state.reason = ((OmegaEntityAccessor) entity).armory$rawRemovalReason();
        }
    }

    private static void acceptStatus(State state, float health, boolean death, Entity.RemovalReason reason) {
        state.statusKnown = true;
        state.death = death;
        state.reason = reason;
        state.alive = Float.isFinite(health) && health > 0 && !death && reason == null;
    }

    public static boolean destructive(Entity.RemovalReason reason) {
        return reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED;
    }

    static void forget(LivingEntity entity) {
        if (!serverSide(entity)) return;
        ((OmegaLivingAccess) entity).armory$integrityState(null);
    }

    static void clear() { session = new Object(); }

    /** Opaque transient field of a wearer. Never serialized or copied to a replacement entity. */
    public static final class State {
        private final Object sessionId = session;
        private float health;
        private boolean healthKnown, healthBusy, statusKnown, statusBusy, alive, death;
        private Entity.RemovalReason reason;

        private State() {}
    }
}
