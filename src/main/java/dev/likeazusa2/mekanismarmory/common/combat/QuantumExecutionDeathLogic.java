package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperEntities;
import dev.likeazusa2.mekanismarmory.common.sniper.NullpointImpact;
import dev.likeazusa2.mekanismarmory.mixin.QuantumExecutionCreditAccessor;
import dev.likeazusa2.mekanismarmory.mixin.QuantumExecutionHealthAccessor;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Strong death core of the Quantum Judgment Unit: one target, one native death, one honest settlement.
 *
 * <h2>Direct death instead of a hit</h2>
 * A verdict does not damage its target: it drives the <b>native death path</b> of exactly this target. The health slot of the
 * entity instance is written directly through {@link QuantumExecutionHealthAccessor}, so a subclass {@code setHealth}
 * override that clamps or floors the value cannot keep a target alive, and {@code LivingEntity#die} is then called with a
 * {@code genericKill} damage source that carries the attacking player as both entity and direct entity. Everything the native
 * death does - attacker credit, kill score, loot, experience, pose, the dragon fight and the dragon's own
 * {@code tickDeath} animation - therefore happens exactly once and exactly as it would for any other player kill.
 *
 * <h2>Identity, not UUID</h2>
 * An attempt is bound to the <b>entity instance</b>, the <b>exact damage source instance</b>, the attacking player and the
 * level it runs in. The health guards, the death-event override, the credit hook and the confirmation hook all match on that
 * identity, so a respawned player, another entity with the same UUID, or another damage source of the same tick can never be
 * touched by a running attempt. Attempts of different targets nest; a second attempt of a target that is already inside an
 * attempt of this thread is rejected instead of being re-entered.
 *
 * <h2>Confirmation</h2>
 * A death is only confirmed by the native method itself: the mixins mark the attempt when {@code LivingEntity#die} reached its
 * final pose change, or when {@code ServerPlayer#die} stored the death location. A subclass that never reaches that point keeps
 * its attempt unconfirmed; the target is then restored to the finite positive health it had before, and nothing else happens -
 * there is no forced removal, no repeated {@code die} call, no free health and no permanent blacklist.
 *
 * <h2>No revival</h2>
 * Once confirmed, a death stays confirmed. A subclass that throws after its {@code super.die()} call has already killed the
 * target natively, so the exception is not turned into a revival. Because a confirmed instance still ticks for its dying
 * duration, a refill of its health slot is refused during the confirming tick and through the complete next server tick as
 * well; the follow-up window is bound to the same instance in the same level and expires at the post phase of that next tick,
 * on a level unload and on a server stop.
 *
 * <h2>Health guard</h2>
 * {@link #allowsHealthWrite(LivingEntity, float)} is the single decision of both mixins that can refill the native health slot
 * ({@code setHealth} and the synchronized data write). It refuses positive writes only on the server, only for the entity whose
 * slot the exact attempt owns, and lets the verdict's own zero write through. Client side data is never affected.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class QuantumExecutionDeathLogic {

    private static final Logger LOGGER = LoggerFactory.getLogger("MekanismArmory/QuantumJudgment");

    /**
     * Bound of the confirmed-instance follow-up window in server ticks, counted from the confirming tick. The guard stays
     * active for the rest of tick {@code N} and for the complete next tick {@code N + 1} (including its entity updates), and
     * the window is dropped at {@code ServerTickEvent.Post} of {@code N + 1}.
     */
    public static final int FOLLOWUP_TICKS = 1;

    /**
     * Running attempts of the current thread, innermost first. Different targets may nest; the same target may not.
     */
    private static final ThreadLocal<Attempt> ACTIVE = new ThreadLocal<>();

    /**
     * Confirmed instances whose lethal health is still owned for the bounded follow-up window. Keyed by identity.
     */
    private static final Map<LivingEntity, Followup> FOLLOWUPS = new IdentityHashMap<>();

    /**
     * Server whose tick count the follow-up windows use, or {@code null} before the first tick.
     */
    private static MinecraftServer followupServer;

    private QuantumExecutionDeathLogic() {
    }

    // -----------------------------------------------------------------------------------------------------------------
    // One attempt
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Runs the native death path for one already validated target.
     *
     * @param attacker attacking server player
     * @param target   exact target instance
     *
     * @return the honest outcome of this attempt
     */
    public static Outcome execute(ServerPlayer attacker, LivingEntity target) {
        return execute(attacker, target, DeathPolicy.FORCE_DEATH);
    }

    public static Outcome execute(ServerPlayer attacker, LivingEntity target, DeathPolicy policy) {
        DamageSource source = attacker != null && attacker.level() instanceof ServerLevel level
              ? strongDeathSource(level, attacker) : null;
        return execute(attacker, target, source, policy);
    }

    /** One native attempt with source attribution and an explicit event-veto policy. */
    public static Outcome execute(ServerPlayer attacker, LivingEntity target, @Nullable DamageSource source, DeathPolicy policy) {
        if (source == null || policy == null || source.getEntity() != attacker) {
            return Outcome.REJECTED;
        }
        if (attacker == null || target == null || target == attacker || target.isRemoved()) {
            return Outcome.REJECTED;
        }
        if (!(attacker.level() instanceof ServerLevel level) || target.level() != level) {
            return Outcome.REJECTED;
        }
        return attempt(attacker, target, source, policy);
    }

    /** Environmental verdict. No player credit, weapon effects or fabricated player damage. */
    public static Outcome executeLunarField(ServerLevel level, LivingEntity target) {
        if (target.level() != level || target.isRemoved() || target.isSpectator()
              || target instanceof Player player && player.isCreative()) {
            return Outcome.REJECTED;
        }
        return attempt(null, target, level.damageSources().genericKill(), DeathPolicy.FORCE_DEATH);
    }

    private static Outcome attempt(@Nullable ServerPlayer attacker, LivingEntity target, DamageSource source, DeathPolicy policy) {
        if (target instanceof Player player) {
            //A verdict never touches a player instance that is not a live server player of this level
            if (!(player instanceof ServerPlayer serverPlayer) || serverPlayer.isRemoved() || !player.isAlive()) {
                return Outcome.REJECTED;
            }
        } else if (!target.isAlive()) {
            return Outcome.REJECTED;
        }
        if (find(target, null) != null) {
            //A second attempt of a target that is already inside an attempt of this thread would re-enter its own death
            return Outcome.REJECTED;
        }
        float previousHealth = target.getHealth();
        if (!isFinitePositive(previousHealth)) {
            //An already dying or broken instance owns no health this unit could restore
            return Outcome.REJECTED;
        }
        //Omega defense hook: offered BEFORE this attempt owns the health slot or forces any death, so a refusing wearer keeps the
        //existing unconfirmed/rejected and refund semantics of the caller and no lethal transaction is ever started.
        if (dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense.preventExecution(target, source)) {
            return Outcome.REJECTED;
        }
        Attempt previous = ACTIVE.get();
        Attempt attempt = new Attempt(target, source, attacker, previousHealth, policy, previous);
        ACTIVE.set(attempt);
        boolean committed = false;
        try {
            writeHealth(target, 0.0F);
            if (target.getHealth() > 0.0F) {
                //The direct slot write did not stick: nothing was started, so nothing may be committed
                return Outcome.UNCONFIRMED;
            }
            target.die(source);
            if (attempt.confirmed) {
                //The native death completed; from here on the target is dead even if the subclass throws afterwards
                committed = true;
                return Outcome.CONFIRMED;
            }
            return Outcome.UNCONFIRMED;
        } catch (RuntimeException | Error exception) {
            if (attempt.confirmed) {
                //Credit, loot and the death itself already ran: a failing subclass after super.die() must not revive it
                committed = true;
                LOGGER.warn("Quantum verdict confirmed the death of {} but its death handler failed afterwards",
                      target.getType(), exception);
                return Outcome.CONFIRMED;
            }
            LOGGER.warn("Quantum verdict could not complete the native death of {}", target.getType(), exception);
            throw exception;
        } finally {
            //Close exactly this attempt and restore the nested outer one before any rollback write happens
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
            if (committed) {
                //A confirmed death stays lethal: repair a refill of the very instance and arm its bounded follow-up window
                if (!target.isRemoved()) {
                    writeHealth(target, 0.0F);
                    armFollowup(target);
                }
            } else if (!target.isRemoved()) {
                restoreHealth(attempt, previousHealth);
            }
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Scope queries used by the mixins
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * {@return whether this thread is currently inside the exact attempt of this target and this damage source instance}.
     *
     * @param target target instance
     * @param source exact damage source instance of the native death
     */
    public static boolean isScopedDeath(LivingEntity target, DamageSource source) {
        return source != null && find(target, source) != null;
    }

    /** Only a scoped force-death policy may override a native death-event veto. */
    public static boolean overridesDeathVeto(LivingEntity target, DamageSource source) {
        Attempt attempt = source == null ? null : find(target, source);
        return attempt != null && attempt.policy == DeathPolicy.FORCE_DEATH;
    }

    /**
     * {@return whether the bounded follow-up window of the exact confirmed instance is currently active}.
     *
     * @param target target instance
     */
    public static boolean isFollowupActive(LivingEntity target) {
        Followup followup = FOLLOWUPS.get(target);
        return followup != null && isValidFollowup(target, followup);
    }

    /**
     * Single health-slot policy of the guards.
     *
     * <p>Only a positive write on the server can be refused, and only for the entity whose slot is owned by the running attempt
     * or by its bounded confirmed follow-up window. The verdict's own zero write, every client-side write and every other
     * entity always pass through, which keeps independent health mutations of other handlers intact.
     *
     * @param target          entity whose health slot is being written
     * @param requestedHealth value the write asked for
     *
     * @return whether the write may proceed
     */
    public static boolean allowsHealthWrite(LivingEntity target, float requestedHealth) {
        if (target == null || target.level() == null || target.level().isClientSide()) {
            return true;
        }
        //Only a write that cannot raise the slot above zero is let through: zero itself for the verdict and a negative native
        //rollback. NaN and positive infinity are refill attempts and must not bypass the guard through a non-finite check.
        if (requestedHealth <= 0.0F) {
            return true;
        }
        if (find(target, null) != null) {
            return false;
        }
        return !isFollowupActive(target);
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Native hooks
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Confirms the exact attempt once the native death method reported its own completion.
     *
     * @param target target instance
     * @param source exact damage source of the native death
     */
    public static void confirmDeath(LivingEntity target, DamageSource source) {
        Attempt attempt = find(target, source);
        if (attempt != null) {
            attempt.confirmed = true;
        }
        // Bind the delayed removal effects to this confirmed death, never to a vetoed attempt.
        if (attempt != null && source.is(NullpointImpact.DAMAGE_TYPE)) {
            target.setData(ArmorySniperEntities.NULLPOINT_DEATH, true);
        } else if (target.hasData(ArmorySniperEntities.NULLPOINT_DEATH)) {
            // A mod may resurrect the same entity instance and it can die normally later.
            target.removeData(ArmorySniperEntities.NULLPOINT_DEATH);
        }
    }

    /**
     * Records the attacker as the kill credit of a death that is really about to run.
     *
     * <p>This mirrors the native credit of a real hit - the combat entry of the damage, the last attacking mob and the last
     * attacking player with its running credit timer - so {@code getKillCredit()}, the kill score, the loot luck and the
     * experience of the verdict all name the attacking player. Only a scoped death of this exact target and source is touched.
     *
     * @param target target instance
     * @param source exact damage source of the native death
     */
    public static void recordDeathCredit(LivingEntity target, DamageSource source) {
        Attempt attempt = find(target, source);
        if (attempt == null || attempt.creditRecorded || target.isRemoved() || (attempt.attacker != null && attempt.attacker.isRemoved())) {
            return;
        }
        if (!isFinitePositive(attempt.previousHealth)) {
            return;
        }
        attempt.creditRecorded = true;
        //The native combat entry feeds the death message; the native kill credit, score and loot luck read the credit timer
        //below, so the same 100 tick value a real player hit stores has to be written explicitly
        target.getCombatTracker().recordDamage(source, attempt.previousHealth);
        if (attempt.attacker == null) return;
        target.setLastHurtByMob(attempt.attacker);
        target.setLastHurtByPlayer(attempt.attacker);
        //The native setter stores tickCount, while a real hit stores the fixed native credit duration. Loot luck, kill score
        //and experience read the timer, so set the same 100 ticks a native hit would leave behind.
        ((QuantumExecutionCreditAccessor) target).setLastHurtByPlayerTime(100);
        attempt.attacker.setLastHurtMob(target);
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Follow-up window
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Maintains the bounded confirmed-instance follow-up windows, one server tick each.
     *
     * @param event native server tick event
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        followupServer = event.getServer();
        pruneFollowups();
    }

    /**
     * Drops every follow-up window of a level that unloads.
     *
     * @param event native level event
     */
    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            clearFollowups(level);
        }
    }

    /**
     * Drops the follow-up window of an entity that leaves its level, so a dimension change cannot keep a stale window.
     *
     * @param event native entity event
     */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        FOLLOWUPS.remove(event.getEntity());
    }

    /**
     * Drops every transient scope when the server stops. Nothing here is persisted.
     *
     * @param event native server event
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        FOLLOWUPS.clear();
        followupServer = null;
    }

    /**
     * Drops every follow-up window of one level.
     *
     * @param level level that is going away
     */
    public static void clearFollowups(ServerLevel level) {
        FOLLOWUPS.entrySet().removeIf(entry -> entry.getValue().level() == level);
    }

    /**
     * Drops every follow-up window of one server.
     *
     * @param server server that is going away
     */
    public static void clearFollowups(MinecraftServer server) {
        FOLLOWUPS.entrySet().removeIf(entry -> entry.getValue().level().getServer() == server);
    }

    private static void armFollowup(LivingEntity target) {
        if (target.isRemoved() || !(target.level() instanceof ServerLevel level)) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return;
        }
        followupServer = server;
        FOLLOWUPS.put(target, new Followup(level, server.getTickCount()));
    }

    private static void pruneFollowups() {
        if (FOLLOWUPS.isEmpty()) {
            return;
        }
        for (Iterator<Map.Entry<LivingEntity, Followup>> iterator = FOLLOWUPS.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<LivingEntity, Followup> entry = iterator.next();
            LivingEntity target = entry.getKey();
            Followup followup = entry.getValue();
            if (!isValidFollowup(target, followup)) {
                iterator.remove();
                continue;
            }
            //The instance is still ticking through its death animation: a refill of its slot is repaired to lethal zero
            if (target.getHealth() > 0.0F) {
                target.getEntityData().set(QuantumExecutionHealthAccessor.getHealthDataAccessor(), 0.0F);
            }
            if (elapsedTicks(followup) >= FOLLOWUP_TICKS) {
                iterator.remove();
            }
        }
    }

    private static boolean isValidFollowup(LivingEntity target, Followup followup) {
        if (target.isRemoved() || target.level() != followup.level()) {
            return false;
        }
        ServerLevel level = followup.level();
        MinecraftServer server = level.getServer();
        if (server == null || followupServer != server || server.getLevel(level.dimension()) != level) {
            return false;
        }
        if (level.getEntity(target.getId()) != target) {
            //A different instance with the same id is never this window's entity
            return false;
        }
        //Active for the confirming tick N and for the whole next tick N + 1. The Post handler of N + 1 removes it, so a
        //refill of the instance is refused through every entity update of N + 1 before the window expires.
        int elapsed = server.getTickCount() - followup.armedAtTick;
        return elapsed >= 0 && elapsed <= FOLLOWUP_TICKS;
    }

    /**
     * {@return the number of ticks this window has been active, or a value past the bound when the server is gone}.
     */
    private static int elapsedTicks(Followup followup) {
        MinecraftServer server = followup.level().getServer();
        if (server == null || followupServer != server) {
            return Integer.MAX_VALUE;
        }
        return server.getTickCount() - followup.armedAtTick;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * {@return the damage source of a verdict: the native generic kill type carrying the attacking player}.
     *
     * @param level    level of the attacker
     * @param attacker attacking player
     */
    @Nullable
    private static DamageSource strongDeathSource(ServerLevel level, ServerPlayer attacker) {
        Holder<DamageType> holder = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
              .getHolder(DamageTypes.GENERIC_KILL).orElse(null);
        if (holder == null) {
            return null;
        }
        return new DamageSource(holder, attacker, attacker);
    }

    /**
     * Writes the native health slot of the target directly.
     *
     * <p>The synchronized slot is written instead of the {@code setHealth} setter, so a subclass that clamps or floors the
     * setter cannot keep the target alive. The value is written while this thread owns the attempt, which is exactly the window
     * in which the health guards of this class allow the verdict's own lethal write.
     *
     * @param target target instance
     * @param health value to store
     */
    private static void writeHealth(LivingEntity target, float health) {
        target.getEntityData().set(QuantumExecutionHealthAccessor.getHealthDataAccessor(), health);
    }

    /**
     * Restores the finite positive health the target had before the unconfirmed attempt.
     *
     * <p>The value goes through the native synchronized slot directly, so the previous health is reproduced exactly and not
     * clamped by a subclass setter.
     */
    private static void restoreHealth(Attempt attempt, float previousHealth) {
        if (!isFinitePositive(previousHealth)) {
            return;
        }
        //The attempt is already closed here, so the guard of this class does not block the rollback write of this entity
        attempt.target.getEntityData().set(QuantumExecutionHealthAccessor.getHealthDataAccessor(),
              previousHealth);
    }

    private static boolean isFinitePositive(float value) {
        return value > 0.0F && Float.isFinite(value);
    }

    @Nullable
    private static Attempt find(LivingEntity target, @Nullable DamageSource source) {
        for (Attempt attempt = ACTIVE.get(); attempt != null; attempt = attempt.previous) {
            if (attempt.target == target && (source == null || attempt.source == source)) {
                return attempt;
            }
        }
        return null;
    }

    /**
     * Outcome of one direct-death attempt.
     */
    public enum Outcome {
        /**
         * The native death method completed and the target is dead.
         */
        CONFIRMED,
        /**
         * The native death method did not confirm the death; a still-present target was restored.
         */
        UNCONFIRMED,
        /**
         * The attempt never started; nothing was mutated.
         */
        REJECTED
    }

    public enum DeathPolicy {
        FORCE_DEATH,
        HONOR_VETO
    }

    /**
     * One running attempt of this thread.
     */
    private static final class Attempt {

        private final LivingEntity target;
        private final DamageSource source;
        @Nullable
        private final ServerPlayer attacker;
        private final float previousHealth;
        private final DeathPolicy policy;
        @Nullable
        private final Attempt previous;
        private boolean confirmed;
        private boolean creditRecorded;

        private Attempt(LivingEntity target, DamageSource source, @Nullable ServerPlayer attacker, float previousHealth, DeathPolicy policy,
              @Nullable Attempt previous) {
            this.target = target;
            this.source = source;
            this.attacker = attacker;
            this.previousHealth = previousHealth;
            this.policy = policy;
            this.previous = previous;
        }
    }

    /**
     * Bounded follow-up window of one confirmed instance. It keeps the exact instance reachable for one tick and is dropped
     * explicitly when it expires, so no dead entity is retained beyond that bound.
     */
    private record Followup(ServerLevel level, int armedAtTick) {
    }
}
