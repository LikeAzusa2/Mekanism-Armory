package dev.likeazusa2.mekanismarmory.common.combat;

import java.lang.ref.WeakReference;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Bounded, transient record of the entity a player explicitly targeted with their primary melee attack.
 *
 * <p>Each thread keeps at most one context, it only lives for the duration of the attack tick it was created in, and every
 * claim it records is settled exactly once. A per-thread slot keeps the logical client and an integrated server from ever
 * sharing (and thus invalidating) each other's attack, while the single slot per thread keeps the storage bounded. This also
 * keeps sweep victims, projectiles and stale hits from ever matching the context.
 *
 * <p>The Atomic Disintegration Unit, the Shield Breaker Unit and the attack amplification reservation each record their own
 * claim, so either unit can be installed alone, both can coexist, and settling one claim never drops or clears another.
 * Settling the last claim drops the context, so nothing of a finished attack can be replayed by a later damage sequence.
 */
public final class PrimaryAttackContext {

    private static final ThreadLocal<PrimaryAttackContext> ACTIVE = new ThreadLocal<>();

    private final WeakReference<Player> player;
    private final WeakReference<LivingEntity> target;
    private final ItemStack weapon;
    private final int attackTick;

    private DamageSource pendingSource;
    private long pendingCost;
    private boolean pending;

    //Shield Breaker Unit claim. It is tracked independently of the disintegration claim so that either unit can be installed
    //alone, both can coexist, and settling one claim never drops the other. The candidate snapshot is recorded in the shield
    //event, but the claim only becomes payable after the post-dispatch finalization step accepted the completed event.
    private DamageSource breakerPendingSource;
    private boolean breakerPending;
    private boolean breakerPayable;
    @Nullable
    private LivingShieldBlockEvent breakerShieldEvent;
    private long breakerUnitCost;
    private int breakerInterruptTicks;
    @Nullable
    private Item breakerShieldItem;
    private int breakerExtraShieldDamage;

    //Energy this attack has to keep available for the attack amplification unit's own late extraction. It is recorded while
    //the other units decide what they can afford and released once the attack pipeline is over, which may be any stage.
    private long amplificationReservation;

    private PrimaryAttackContext(Player player, LivingEntity target, ItemStack weapon) {
        this.player = new WeakReference<>(player);
        this.target = new WeakReference<>(target);
        this.weapon = weapon;
        this.attackTick = player.tickCount;
    }

    /**
     * Records the target of the attack that is about to be performed. Any previous context of this thread is replaced, so
     * the storage stays bounded to a single entry.
     */
    public static void record(Player player, LivingEntity target, ItemStack weapon) {
        ACTIVE.set(new PrimaryAttackContext(player, target, weapon));
    }

    /**
     * {@return the live context matching this player, primary target and mainhand stack, or {@code null}}.
     *
     * <p>A mismatch (different target such as a sweep victim, different stack, or a later tick) invalidates and clears the
     * stored context, so a stale or non-proccing primary attempt cannot be replayed as a valid attack.
     */
    @Nullable
    public static PrimaryAttackContext match(Player player, LivingEntity target, ItemStack weapon) {
        PrimaryAttackContext context = ACTIVE.get();
        if (context == null) {
            return null;
        }
        if (!context.matches(player, target, weapon)) {
            clear();
            return null;
        }
        return context;
    }

    /**
     * {@return the context whose damage sequence is expected to finish for this target/source, or {@code null}}.
     *
     * <p>The source is compared by identity: the damage source instance of the attack is the same instance that reaches the
     * incoming damage handler and the post damage event, so unrelated damage of the same tick cannot match.
     */
    @Nullable
    public static PrimaryAttackContext pendingFor(LivingEntity target, DamageSource source) {
        PrimaryAttackContext context = ACTIVE.get();
        if (context == null || !context.pending) {
            return null;
        }
        Player player = context.player.get();
        if (context.target.get() != target || context.pendingSource != source || player == null || player.tickCount != context.attackTick) {
            return null;
        }
        return context;
    }

    /**
     * {@return the context whose Shield Breaker damage sequence is expected to finish for this target/source, or
     * {@code null}}.
     *
     * <p>Like {@link #pendingFor(LivingEntity, DamageSource)} the source is compared by identity so unrelated damage of the
     * same tick cannot match.
     */
    @Nullable
    public static PrimaryAttackContext breakerPendingFor(LivingEntity target, DamageSource source) {
        PrimaryAttackContext context = ACTIVE.get();
        if (context == null || !context.breakerPending) {
            return null;
        }
        Player player = context.player.get();
        if (context.target.get() != target || context.breakerPendingSource != source || player == null || player.tickCount != context.attackTick) {
            return null;
        }
        return context;
    }

    /**
     * {@return the context that recorded the given shield event as its Shield Breaker candidate, or {@code null}}.
     *
     * <p>The event is compared by identity, because every damage sequence creates its own shield event instance. The attack
     * context has to still belong to the same tick, otherwise a stale candidate can never be finalized.
     */
    @Nullable
    public static PrimaryAttackContext candidateFor(LivingShieldBlockEvent event) {
        PrimaryAttackContext context = ACTIVE.get();
        if (context == null || !context.breakerPending || context.breakerShieldEvent != event) {
            return null;
        }
        Player player = context.player.get();
        if (player == null || player.tickCount != context.attackTick) {
            return null;
        }
        return context;
    }

    /**
     * {@return the context whose attack pipeline is still running for this target/source, or {@code null}}.
     *
     * <p>Unlike the per-unit lookups this matches on target, source and attack tick alone, so a stage that has to release a
     * reservation or a claim can still find its attack after one unit has already settled its own claim.
     */
    @Nullable
    public static PrimaryAttackContext activeFor(LivingEntity target, DamageSource source) {
        PrimaryAttackContext context = ACTIVE.get();
        if (context == null) {
            return null;
        }
        Player player = context.player.get();
        if (context.target.get() != target || context.pendingSource != source || player == null || player.tickCount != context.attackTick) {
            return null;
        }
        return context;
    }

    public static void clear() {
        ACTIVE.remove();
    }

    private boolean matches(Player player, LivingEntity target, ItemStack weapon) {
        return this.player.get() == player && this.target.get() == target && this.weapon == weapon
              && player.tickCount == this.attackTick;
    }

    /** {@return whether a disintegration bonus was already applied to the damage sequence of this attack} */
    public boolean isPending() {
        return this.pending;
    }

    /** {@return the disintegration cost currently owed for this attack without consuming it, or {@code 0} if none is owed} */
    public long peekPendingCost() {
        return this.pending ? this.pendingCost : 0L;
    }

    /** Marks that a disintegration bonus was added to the given damage sequence and that its cost is owed on success. */
    public void markPending(DamageSource source, long cost) {
        this.pendingSource = source;
        this.pendingCost = cost;
        this.pending = true;
    }

    /**
     * {@return the owed cost and clears the disintegration claim so it can never be charged twice}.
     *
     * <p>A pending Shield Breaker claim survives this call, so either unit can settle first and the other still finishes.
     */
    public long consume() {
        long cost = this.pending ? this.pendingCost : 0L;
        this.pending = false;
        this.pendingCost = 0L;
        releaseIfSettled();
        return cost;
    }

    /** {@return whether a Shield Breaker candidate was recorded for the damage sequence of this attack} */
    public boolean isBreakerPending() {
        return this.breakerPending;
    }

    /**
     * Records the Shield Breaker candidate of this attack without adding any shield damage yet.
     *
     * <p>The exact event, source, unit cost, interrupt ticks, shield item and configured extra shield damage are retained so
     * the post-dispatch finalization step can accept or drop the candidate against the completed event and the final
     * affordability.
     *
     * @param extraShieldDamage extra shield durability this unit would add to the event if the candidate is accepted
     */
    public void markBreakerCandidate(DamageSource source, LivingShieldBlockEvent shieldEvent, long unitCost, int interruptTicks,
          Item shieldItem, int extraShieldDamage) {
        this.breakerPending = true;
        this.breakerPayable = false;
        this.breakerPendingSource = source;
        this.breakerShieldEvent = shieldEvent;
        this.breakerUnitCost = unitCost;
        this.breakerInterruptTicks = interruptTicks;
        this.breakerShieldItem = shieldItem;
        this.breakerExtraShieldDamage = extraShieldDamage;
    }

    /**
     * Marks the recorded candidate as accepted by the finalization step, i.e. its extra shield damage was appended to the
     * final event and the post-damage stage may pay the cost and interrupt once.
     */
    public void markBreakerPayable() {
        this.breakerPayable = true;
    }

    /** {@return whether the recorded candidate was accepted by the finalization step and may be paid} */
    public boolean isBreakerPayable() {
        return this.breakerPayable;
    }

    /** {@return the exact shield block event retained for the Shield Breaker claim, or {@code null} if none is pending} */
    @Nullable
    public LivingShieldBlockEvent getBreakerShieldEvent() {
        return this.breakerShieldEvent;
    }

    /** {@return the energy cost snapshotted for the Shield Breaker claim} */
    public long getBreakerUnitCost() {
        return this.breakerUnitCost;
    }

    /** {@return the block interrupt ticks snapshotted for the Shield Breaker claim} */
    public int getBreakerInterruptTicks() {
        return this.breakerInterruptTicks;
    }

    /** {@return the shield item snapshotted for the Shield Breaker claim, or {@code null} if none is pending} */
    @Nullable
    public Item getBreakerShieldItem() {
        return this.breakerShieldItem;
    }

    /** {@return the extra shield durability the Shield Breaker claim would add to the retained event, or {@code 0}} */
    public int getBreakerExtraShieldDamage() {
        return this.breakerExtraShieldDamage;
    }

    /**
     * {@return whether this attack is already fully settled, so it can never trigger a unit again}.
     *
     * <p>The attack amplification reservation alone does not keep an attack alive: a rejected or fully blocked hit never
     * reaches the late extraction, so it must not leave a replayable reservation behind either.
     */
    public boolean isSettled() {
        return !this.pending && !this.breakerPending;
    }

    /**
     * Settles the Shield Breaker claim of this attack.
     *
     * @return {@code true} if this call settled it, {@code false} if it was already settled and the effect must not repeat
     */
    public boolean consumeBreaker() {
        boolean first = this.breakerPending;
        clearBreakerClaim();
        return first;
    }

    /**
     * Drops an unsettled Shield Breaker claim without any effect, so it can never be paid or replayed later.
     *
     * <p>Used when the finalization step rejects the candidate: a late cancellation, a finally non-blocking event, an
     * unaffordable hit or any other failed recheck must leave no extra wear, cost, cooldown or stop-use. The disintegration
     * claim and the amplification reservation are untouched, so each unit of the attack stays independent.
     */
    public void releaseBreakerClaim() {
        clearBreakerClaim();
    }

    private void clearBreakerClaim() {
        this.breakerPending = false;
        this.breakerPayable = false;
        this.breakerShieldEvent = null;
        this.breakerUnitCost = 0L;
        this.breakerInterruptTicks = 0;
        this.breakerShieldItem = null;
        this.breakerExtraShieldDamage = 0;
        releaseIfSettled();
    }

    /**
     * Sets the energy to keep available for the attack amplification unit's late extraction.
     *
     * <p>Only the larger of the recorded and the supplied amount is kept, so the reservation of the attack amplification unit
     * cannot be lowered by another unit of the same attack.
     */
    public void reserveForAmplification(long reservation) {
        if (reservation > this.amplificationReservation) {
            this.amplificationReservation = reservation;
        }
    }

    /**
     * {@return the energy this attack has to keep available for the attack amplification unit's late extraction}.
     *
     * <p>This is the reservation floor shared by both Armory units of the attack. It is not spent by them; the attack
     * amplification unit extracts its own cost later in {@code AtomicEdgeItem#hurtEnemy}.
     */
    public long getAmplificationReservation() {
        return this.amplificationReservation;
    }

    /**
     * Drops the attack amplification reservation of this attack once the attack pipeline is over.
     *
     * <p>The attack amplification unit extracts its cost in {@code AtomicEdgeItem#hurtEnemy}, which runs after the damage
     * sequence of the primary target. Releasing the reservation here cannot let another unit overspend, because every unit
     * of this attack has already decided and charged by then.
     */
    public void releaseAmplificationReservation() {
        this.amplificationReservation = 0L;
    }

    /**
     * Drops this thread's context once nothing of the attack is left to settle.
     *
     * <p>Keeping a settled context around would let a second damage sequence of the same tick (a sweep victim, or a shield
     * event fired again for the same attack) pay a unit a second time, so the context is removed as soon as it is settled.
     */
    private void releaseIfSettled() {
        if (ACTIVE.get() == this && isSettled()) {
            clear();
        }
    }

    @Nullable
    public Player getPlayer() {
        return this.player.get();
    }

    public ItemStack getWeapon() {
        return this.weapon;
    }
}
