package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Shared entry point and settlement schedule of the Armory combat units.
 *
 * <p>This class owns the only short-lived attack snapshot of the new units. It is deliberately independent of
 * {@link PrimaryAttackContext}, because the legacy Atomic Disintegration and Shield Breaker units clear that context in their
 * own post-damage handlers, which run before the shared post-damage stage of the new units. The snapshot is created from
 * {@link AttackEntityEvent} (the very first step of {@code Player#attack}, before the target is hurt), is matched by target
 * identity, damage source identity, attack tick and main-hand stack identity, and is dropped as soon as the attack is
 * settled. Sweep victims, off-hand hits, projectiles, mob attacks, secondary damage of the same attack and any replay of an
 * already settled attack therefore never match it, and a cancelled attack clears it immediately.
 *
 * <p>On every valid primary target post-damage event - that is, a hit that really applied health damage or absorbed
 * absorption - the shared stage runs in this order:
 * <ol>
 * <li>{@link CombatTargetState#initialMaxHealth(LivingEntity)} takes (or refreshes) the health baseline before any unit
 * changes the maximum health,</li>
 * <li>the Temporal Overdrive fee is already settled by its own earlier post-damage handler, the Phase Penetration fee is
 * settled here, both before any damage-follow-up unit and both after the legacy units,</li>
 * <li>{@code NuclearDamageCombat}, {@code ChainFissionCombat}, {@code GravitationalConfinementCombat} and
 * {@code AntimatterExecutionCombat} are called in that fixed order.</li>
 * </ol>
 *
 * <p>{@link #hurtSecondary(LivingEntity, DamageSource, float)} is the single supported way for a unit to deal an extra native
 * hit. It marks the thread as being inside secondary damage, so no new unit entry point can trigger recursively from it,
 * while the outer attack snapshot and its energy reservations stay intact.
 *
 * <p>A partially charged swing is deliberately admitted only for the Temporal Overdrive Unit: its invulnerability bypass is
 * meant for the actual {@code Player#attack} path with any remaining cooldown, while every other unit keeps the full-charge
 * requirement of {@link #match(DamageSource, LivingEntity)} and of the shared settlement stage.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class AdvancedCombatEvents {

    private static final ThreadLocal<AttackSnapshot> SNAPSHOT = new ThreadLocal<>();
    private static final ThreadLocal<Deque<AttackSnapshot>> SNAPSHOT_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Integer> SECONDARY_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Deque<SecondaryFrame>> SECONDARY_FRAMES = ThreadLocal.withInitial(ArrayDeque::new);
    /**
     * One frame for every running native {@code LivingEntity#hurt} call of this thread, innermost first. The mixin wraps
     * every native call unconditionally and stores the frame it opened, so a call that ends can only ever close its own
     * frame - never the frame of an outer call, whatever the target, source or outcome of the call was.
     */
    private static final ThreadLocal<Deque<HurtFrame>> HURTS = ThreadLocal.withInitial(ArrayDeque::new);

    private AdvancedCombatEvents() {
    }

    /**
     * Records the primary target of the attack that is about to be performed.
     *
     * <p>Lowest priority with cancelled events enabled so a cancelling listener of the attack is observed. A new attack of
     * this thread is nested only when a native hurt call of this thread is really running, which is the real re-entrant case
     * (a follow-up effect or an incoming-damage listener attacking something). A nested attack sets the outer attack aside
     * instead of replacing it, so the outer hit keeps its reservation and its settlement; the outer attack is restored when
     * the nested attack settles.
     *
     * <p>A cancelled or otherwise invalid attack never touches the running state at all, so a pending candidate of a later
     * attack can never be lost by it.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onAttackEntity(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (player.level().isClientSide()) {
            return;
        }
        //A secondary hit is a follow-up of an attack that is already running: it may never open an attack of its own
        if (isSecondary()) {
            return;
        }
        Entity attackTarget = event.getTarget();
        if (attackTarget instanceof PartEntity<?> part) {
            attackTarget = part.getParent();
        }
        if (event.isCanceled() || !(attackTarget instanceof LivingEntity target)
              || !(player.getMainHandItem().getItem() instanceof AtomicEdgeItem)) {
            //Only a real attack of this thread can replace the running state, and a cancelled or invalid attack keeps it
            if (!insidePrimaryHurt()) {
                clear();
            }
            return;
        }
        AttackSnapshot previous = SNAPSHOT.get();
        if (insidePrimaryHurt() && previous != null) {
            SNAPSHOT_STACK.get().push(previous);
        }
        AttackSnapshot snapshot = new AttackSnapshot(player, target, player.getMainHandItem(), player.tickCount,
              player.getAttackStrengthScale(0.5F) >= 1.0F);
        SNAPSHOT.set(snapshot);
        TemporalOverdriveCombat.arm(snapshot);
    }

    /**
     * Attaches the damage source, the pre-bonus damage and the amplification reservation to the running attack.
     *
     * <p>Highest priority so the value is read before the legacy Atomic Disintegration unit adds its own bonus to the same
     * container. The recorded damage is the "normal" primary melee damage every new unit has to reason about.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        //Every native hurt call of this thread is wrapped, so the running frame alone cannot mean "re-entrant": the
        //ownership of the exact primary frame of the attack is decided in match()
        if (event.isCanceled() || isSecondary()) {
            return;
        }
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        AttackSnapshot snapshot = matchIncoming(event.getSource(), target);
        if (snapshot == null) {
            return;
        }
        if (snapshot.source == null) {
            snapshot.source = event.getSource();
            snapshot.originalDamage = event.getContainer().getNewDamage();
            snapshot.amplificationReservation = AtomicDisintegrationCombat.reservedForAttackAmplification(snapshot.weapon);
        }
    }

    // Capture the same primary hurt frame after incoming bonuses, before victim-specific mitigation.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void captureFissionDamage(LivingIncomingDamageEvent event) {
        if (isSecondary() || event.getEntity().level().isClientSide()) return;
        AttackSnapshot snapshot = match(event.getSource(), event.getEntity());
        if (snapshot != null) snapshot.fissionBase = event.getContainer().getNewDamage();
    }

    /**
     * Shared settlement stage of a valid primary hit.
     *
     * <p>Lowest priority so both legacy units have already settled their own claims in their normal-priority handlers and
     * the Temporal Overdrive fee has already been paid by its own earlier handler. A hit that applied neither health damage
     * nor absorption (a full shield block or a hit that was cancelled before damage) settles nothing, charges nothing and
     * releases every reservation of the attack: a pending candidate that never reached its own native hit keeps nothing.
     *
     * <p>Only the attack that owns the post of this exact native hurt call can settle here, so a re-entrant hit of the same
     * target with the same source instance can neither settle nor replay the outer attack. A partially charged swing, which
     * only the Temporal Overdrive Unit may own, settles nothing here either: its own fee was paid by its earlier handler and
     * every other unit keeps its full-charge requirement.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamagePost(LivingDamageEvent.Post event) {
        double consumed = 0.0D;
        HurtFrame hurt = ownerOfPost(event.getEntity(), event.getSource());
        if (hurt != null) {
            //The post of a native call is always recorded on the frame of exactly that call, so a later post of the same
            //stage can never be credited to an outer call
            hurt.event = event;
            consumed = event.getNewDamage() + event.getReduction(DamageContainer.Reduction.ABSORPTION);
            if (hurt.secondary != null) {
                //Only the native frame that really owns this secondary hit may write its consumption, so a re-entrant hit of
                //the same target with the same source instance keeps the outer result false
                hurt.secondary.observe(consumed);
            }
            AttackSnapshot owner = hurt.attack();
            if (owner != null && owner.primaryPostFrame == hurt) {
                //Only the attack's own native hit reports its post stage, so a re-entrant raw hit that reuses the same
                //target and source keeps this attack waiting for its own post
                owner.primaryPostReported = true;
            }
        }
        if (isSecondary()) {
            return;
        }
        AttackSnapshot snapshot = activeFor(event.getEntity(), event.getSource());
        if (snapshot == null || snapshot.posted) {
            return;
        }
        Player player = snapshot.player.get();
        if (player == null) {
            release(snapshot);
            return;
        }
        if (!snapshot.primaryPostReported) {
            if (snapshot.primaryPostFrame != null) {
                //A raw re-entrant hit of the same target and source reached this stage first; the attack's own native hit is
                //still running, so the shared stage of the re-entered hit must not settle, charge or replay it
                return;
            }
            //No native hurt call of this thread was seen for the recorded attack (it was rejected before the wrapper or
            //never reached it): a pending candidate that never performed a hit keeps no reservation at all
            snapshot.markSettled();
            release(snapshot);
            return;
        }
        if (player.getMainHandItem() != snapshot.weapon) {
            //The stack left the main hand during the damage sequence, so no unit of this attack may run or be paid
            snapshot.markSettled();
            release(snapshot);
            return;
        }
        snapshot.markSettled();
        //The snapshot and its amplification reservation deliberately stay alive until the own native hurt call of this
        //attack ends, so a follow-up around this stage still sees the outer reservation. The ending native call always
        //releases what is left here, whether the stage ran, was skipped, or threw (see {@link #endHurt}).
        if (consumed <= 0.0D) {
            //A fully blocked or otherwise void hit: no follow-up unit runs and nothing is charged
            return;
        }
        if (!snapshot.isCharged()) {
            //A partially charged swing: only the Temporal Overdrive Unit may act on it, and its own fee was already paid by
            //its earlier post-damage handler. Every other unit keeps its full-charge requirement, so the shared stage of
            //this hit stops here and no baseline or follow-up unit of another module runs.
            return;
        }
        LivingEntity target = event.getEntity();
        //Take the shared baseline before any unit is allowed to change the maximum health of the target
        CombatTargetState.initialMaxHealth(target);
        PhasePenetrationCombat.settle(snapshot, player, target);
        NuclearDamageCombat.onMeleeHit(player, target, snapshot.weapon);
        ChainFissionCombat.onMeleeHit(player, target, snapshot.weapon, snapshot.fissionBase);
        GravitationalConfinementCombat.onMeleeHit(player, target, snapshot.weapon);
        AntimatterExecutionCombat.onMeleeHit(player, target, snapshot.weapon);
    }

    /**
     * Performs exactly one native hit for a unit's secondary effect and reports whether that hit really consumed health or
     * absorption.
     *
     * <p>The call is wrapped in a thread-local depth, so every new primary-hit entry point of the Armory units can exclude
     * secondary damage and no unit can trigger itself or another unit recursively. The outer attack snapshot and its energy
     * reservations stay untouched for the whole nested call, which is what keeps the native attack amplification reservation
     * of the outer hit valid while a follow-up effect resolves.
     *
     * <p>The returned value is <b>not</b> the raw {@code LivingEntity#hurt} result. The native result is {@code true} for a
     * hit that a shield fully blocked or that a pre-damage handler reduced to zero, which would break the refund contract of
     * the callers that only pay for a hit that really did something. Instead, this method records the {@link LivingDamageEvent.Post}
     * of exactly this call (matched by the native hurt frame of the current call) and returns {@code true}
     * only when that post observed health damage or absorption consumption greater than zero. A full shield block, a
     * pre-damage reduction to zero, a cancelled hit, a rejected hit and an invulnerable hit therefore return {@code false},
     * while pure absorption, a totem-protected hit and a real damaging hit return {@code true} (a totem is detected from the
     * post damage, not from the final health difference, so a lethal hit saved by a totem still counts as a real hit).
     *
     * <p>The frame of this call is pushed by the mixin before the native hit runs; only the innermost, directly outstanding
     * frame is bound to this call, so a deeper raw hit gets its own frame and never writes this result.
     *
     * @param target entity to hurt
     * @param source damage source of the secondary hit
     * @param amount damage amount before reductions
     *
     * @return whether the native pipeline applied health damage or consumption for this hit
     */
    public static boolean hurtSecondary(LivingEntity target, DamageSource source, float amount) {
        SecondaryFrame frame = new SecondaryFrame(target, source);
        hurtSecondary(frame, amount);
        return frame.applied();
    }

    // Callers with a prepaid batch also need the native result if a later callback throws.
    static void hurtSecondary(SecondaryFrame frame, float amount) {
        Deque<SecondaryFrame> frames = SECONDARY_FRAMES.get();
        frames.push(frame);
        int depth = SECONDARY_DEPTH.get();
        SECONDARY_DEPTH.set(depth + 1);
        try {
            frame.target.hurt(frame.source, amount);
        } finally {
            if (depth == 0) {
                SECONDARY_DEPTH.remove();
            } else {
                SECONDARY_DEPTH.set(depth);
            }
            frames.pop();
            if (frames.isEmpty()) {
                SECONDARY_FRAMES.remove();
            }
        }
    }

    /**
     * Opens the frame of one native {@code LivingEntity#hurt} call of this thread.
     *
     * <p>Called by the {@code dev.likeazusa2.mekanismarmory.mixin.TemporalHurtScopeCombat} mixin for <em>every</em> native call, right
     * before the method runs, and paired with {@link #endHurt(HurtFrame)} with the returned frame in its {@code finally}
     * block. Because every call - primary, secondary, raw re-entrant or foreign - gets its own frame, the stack always
     * matches the real native call stack of this thread and an ending call can never pop a frame it did not push.
     *
     * @param target entity that is about to be hurt
     * @param source damage source of that call
     *
     * @return the frame of that call, always non-{@code null}
     */
    public static HurtFrame beginHurt(LivingEntity target, DamageSource source) {
        AttackSnapshot snapshot = SNAPSHOT.get();
        Deque<SecondaryFrame> frames = SECONDARY_FRAMES.get();
        //Only the first native call a secondary hit issues is the hit itself; a deeper hurt gets its own frame and never
        //writes the consumption of the secondary hit it re-entered
        SecondaryFrame secondary = null;
        if (!frames.isEmpty() && !frames.peek().bound && frames.peek().matches(target, source)) {
            secondary = frames.peek();
            secondary.bound = true;
        }
        //Only the first matching native call of the attack owns the snapshot: a secondary call, a raw re-entrant hit of the
        //same target and source and any foreign call get a frame of their own, but never own the outer snapshot
        AttackSnapshot owner = null;
        if (snapshot != null && secondary == null && snapshot.primaryPostFrame == null && !snapshot.primaryPostReported
              && snapshot.matchesHurt(target, source)) {
            owner = snapshot;
            snapshot.hurtDepth++;
        }
        HurtFrame frame = new HurtFrame(target, source, owner, secondary);
        if (owner != null) {
            owner.primaryPostFrame = frame;
        }
        HURTS.get().push(frame);
        return frame;
    }

    /**
     * Closes exactly the native hurt call frame that was opened by {@link #beginHurt}.
     *
     * <p>A native hit that never reaches the shared post-damage stage - cancelled, fully blocked, reduced to zero before the
     * damage, rejected by the invulnerability of a second source, or failed by an exception - has no other chance to drop its
     * reservation, so the reservation of the attack that opened this frame is released here. Only the frame's own attack is
     * touched; a re-entrant hit never inherits, releases or takes over the outer call.
     *
     * @param frame frame returned by {@link #beginHurt} for this call
     */
    public static void endHurt(HurtFrame frame) {
        Deque<HurtFrame> hurts = HURTS.get();
        //Strict identity pairing: only the frame of this call is removed, never the frame of an outer call. A nested call
        //that ends therefore restores the outer scope immediately instead of waiting for every native frame to be empty.
        hurts.remove(frame);
        if (hurts.isEmpty()) {
            HURTS.remove();
        }
        AttackSnapshot snapshot = frame.attack();
        if (snapshot == null || frame != snapshot.primaryPostFrame) {
            //A secondary, raw re-entrant or foreign native call owns no snapshot: it only closes its own frame
            return;
        }
        if (snapshot.hurtDepth > 0) {
            snapshot.hurtDepth--;
        }
        if (snapshot != SNAPSHOT.get()) {
            //The attack of this frame was set aside by a nested attack that never completed its own native hit. Dropping it
            //from the pending stack keeps a dead attack from being restored over the nested one, and the current attack keeps
            //its own frame and reservation untouched.
            Deque<AttackSnapshot> stack = SNAPSHOT_STACK.get();
            stack.remove(snapshot);
            if (stack.isEmpty()) {
                SNAPSHOT_STACK.remove();
            }
            return;
        }
        //The own native call of the attack ended. Everything the attack still held is dropped here - after its post-damage
        //stage and after every follow-up secondary hit that runs inside this native call - whether the hit succeeded, was
        //cancelled, rejected, blocked, zeroed or threw. Unrelated outer native frames never prevent this cleanup.
        release(snapshot);
    }

    /**
     * {@return whether the current thread is inside a secondary hit performed by {@link #hurtSecondary}}.
     */
    public static boolean isSecondary() {
        return SECONDARY_DEPTH.get() > 0;
    }

    /**
     * {@return whether a native hurt call of the recorded primary attack of this thread is currently running}.
     *
     * <p>Only meaningful while a native hurt is running: the attack's own primary hit is its outermost native hurt call, so any
     * hit that re-entered from inside another native hurt of this thread is re-entrant. Such a hit must not act as the primary
     * hit of the attack, because the outer hit still owns the charge and the settlement.
     */
    static boolean insidePrimaryHurt() {
        return !HURTS.get().isEmpty();
    }

    /**
     * {@return the energy that must stay reserved for the native attack amplification unit's own late extraction during the
     * running main attack of this weapon, or {@code 0} outside such an attack}.
     *
     * <p>The attack amplification unit extracts its cost in {@code AtomicEdgeItem#hurtEnemy}, after the whole damage sequence,
     * so every unit that spends during the damage sequence has to leave this amount untouched. This is only true while the
     * recorded main attack of this weapon is still running on this thread: an independent moment (a released quantum verdict, a
     * per-tick field, an attribute query outside an attack) has no reservation at all. The value is kept for the whole attack,
     * including the follow-up secondary damage of the B/C units, because {@code posted} only means the follow-up units already
     * ran - it does not mean {@code hurtEnemy} already extracted the cost.
     *
     * @param weapon Atomic Edge stack
     */
    static long amplificationReserveFor(ItemStack weapon) {
        AttackSnapshot snapshot = ownerOfRunningFrame(weapon);
        if (snapshot == null) {
            return 0L;
        }
        Player player = snapshot.player.get();
        if (player == null || player.tickCount != snapshot.tick) {
            return 0L;
        }
        //Inside the own native call the recorded reservation is already filled; the stack value is the deterministic fallback
        return snapshot.amplificationReservation > 0L
              ? snapshot.amplificationReservation
              : AtomicDisintegrationCombat.reservedForAttackAmplification(weapon);
    }

    /**
     * {@return the cost a unit reserved on this weapon for the running attack and has not paid yet}.
     *
     * <p>Used by {@link AdvancedEnergy#preLegacyReserve(ItemStack)}. A reservation only survives while its attack is the
     * current attack of the current thread, so a missed, cancelled or otherwise unfinished attack can never keep energy
     * reserved forever.
     *
     * @param weapon Atomic Edge stack
     */
    static long reservedCost(ItemStack weapon) {
        AttackSnapshot snapshot = ownerOfRunningFrame(weapon);
        if (snapshot == null || snapshot.reservedCost <= 0L) {
            return 0L;
        }
        Player player = snapshot.player.get();
        if (player == null || player.tickCount != snapshot.tick) {
            return 0L;
        }
        return snapshot.reservedCost;
    }

    /**
     * {@return the attack whose own native hurt call is running on this thread for this weapon, or {@code null}}.
     *
     * <p>Only a native scope that really owns a snapshot is recognised, so a candidate that never performed a native call
     * holds no reservation. The running frames are searched from the innermost one outwards, so a secondary or raw re-entrant
     * native call of the same weapon still finds the still-running reservation of the outer attack it runs inside.
     *
     * @param weapon Atomic Edge stack
     */
    @Nullable
    private static AttackSnapshot ownerOfRunningFrame(ItemStack weapon) {
        for (HurtFrame frame : HURTS.get()) {
            AttackSnapshot attack = frame.attack();
            if (attack != null && attack.weapon == weapon && attack.primaryPostFrame == frame) {
                return attack;
            }
        }
        return null;
    }

    /**
     * {@return the live attack snapshot of this thread that belongs to the given target and source, or {@code null}}.
     *
     * <p>Used by the unit stages that have to know whether a damage event belongs to the recorded primary attack.
     */
    @Nullable
    static AttackSnapshot activeFor(LivingEntity target, DamageSource source) {
        AttackSnapshot snapshot = SNAPSHOT.get();
        if (snapshot == null || snapshot.source == null || snapshot.source != source
              || !ownsCurrentFrame(snapshot, target, source)) {
            //A secondary, raw re-entrant or foreign native call never acts for the attack it is nested in
            return null;
        }
        Player player = snapshot.player.get();
        if (player == null || snapshot.target.get() != target || player.tickCount != snapshot.tick) {
            return null;
        }
        return snapshot;
    }

    /**
     * {@return whether the innermost native hurt call of this thread is the own primary call of the given attack}.
     *
     * <p>The identity of the exact native call is what decides ownership: the current top frame has to be the attack's own
     * primary frame <em>and</em> has to carry exactly this target and source. A raw re-entrant hit of the same target and
     * source owns a frame of its own and is therefore never the call of the attack, and no ancestor frame is ever used as a
     * fallback.
     *
     * @param snapshot running attack of this thread
     * @param target   entity of the event that is being judged
     * @param source   damage source of the event that is being judged
     */
    static boolean ownsCurrentFrame(AttackSnapshot snapshot, LivingEntity target, DamageSource source) {
        HurtFrame top = HURTS.get().peek();
        return top != null && top.secondary == null && top == snapshot.primaryPostFrame && top.matches(target, source);
    }

    /**
     * {@return the still-waiting native hurt frame of the recorded primary attack of this thread, or {@code null}}.
     *
     * <p>Used by {@link TemporalOverdriveCombat#consumeBypass(AdvancedCombatEvents.HurtFrame, LivingEntity, DamageSource)}:
     * the bypass belongs to the exact frame of the current native call, so a raw re-entrant hurt of the same target and
     * source can never take it from the outer hit.
     */
    @Nullable
    static HurtFrame currentPrimaryHurt() {
        AttackSnapshot snapshot = SNAPSHOT.get();
        if (snapshot == null) {
            return null;
        }
        //Only the innermost frame may be the primary call of the attack, and only when it is the owner frame itself: the
        //frames of ancestors are never used as a fallback
        HurtFrame top = HURTS.get().peek();
        return top != null && top.secondary == null && top == snapshot.primaryPostFrame ? top : null;
    }

    /**
     * {@return the native hurt frame that owns the post of the given target and source, or {@code null}}.
     *
     * <p>The frame has to be the innermost frame with exactly this target and source that still waits for its post, so a
     * re-entrant hit of the same target and source is always credited to its own frame.
     */
    @Nullable
    private static HurtFrame ownerOfPost(LivingEntity target, DamageSource source) {
        //Only the innermost frame can own the post that is being dispatched right now; ancestors are never scanned
        HurtFrame top = HURTS.get().peek();
        if (top == null || !top.matches(target, source)) {
            return null;
        }
        return top.isWaiting() ? top : null;
    }

    /**
     * {@return the live attack snapshot of this thread that matches the given damage source and target, or {@code null}}.
     *
     * <p>This is the strict full-charge variant: only a fully charged primary swing can attach its damage source here, which is
     * what keeps every other unit on its full-charge requirement. The Temporal Overdrive Unit uses
     * {@link #matchIncoming(DamageSource, LivingEntity)} instead, which additionally admits a partially charged swing of that
     * unit.
     */
    @Nullable
    static AttackSnapshot match(DamageSource source, LivingEntity target) {
        return match(source, target, false);
    }

    /**
     * {@return the live attack snapshot that may attach its damage source and original damage to the given hit, or
     * {@code null}}.
     *
     * <p>A fully charged primary swing always matches. A partially charged swing matches only when the Temporal Overdrive Unit
     * engaged this very attack, because that unit explicitly breaks the hurt invulnerability window for partial swings and its
     * settlement stage identifies the attack by its damage source. Without that engagement the partial swing behaves exactly as
     * before: it stays invisible to the shared dispatcher and no other unit can act on it.
     */
    @Nullable
    static AttackSnapshot matchIncoming(DamageSource source, LivingEntity target) {
        AttackSnapshot snapshot = match(source, target, true);
        return snapshot == null || snapshot.isCharged() || snapshot.isTemporalEngaged() ? snapshot : null;
    }

    @Nullable
    private static AttackSnapshot match(DamageSource source, LivingEntity target, boolean allowPartialCharge) {
        AttackSnapshot snapshot = SNAPSHOT.get();
        if (snapshot == null || snapshot.posted) {
            return null;
        }
        Player player = snapshot.player.get();
        if (player == null) {
            restoreOrRemove(snapshot);
            return null;
        }
        if ((!allowPartialCharge && !snapshot.charged) || snapshot.target.get() != target
              || snapshot.weapon != player.getMainHandItem() || player.tickCount != snapshot.tick) {
            return null;
        }
        if (snapshot.source != null && snapshot.source != source) {
            return null;
        }
        //Only a direct player attack of this player is the recorded primary hit; projectiles and mob attacks never match
        if (!source.is(DamageTypes.PLAYER_ATTACK) || source.getEntity() != player || source.getDirectEntity() != player) {
            return null;
        }
        //The damage has to come from the own native hurt call of this attack; a raw re-entrant hit of the same target and
        //source owns a different frame and never re-attaches the source or overwrites the recorded damage of the attack
        return ownsCurrentFrame(snapshot, target, source) ? snapshot : null;
    }

    private static void clear() {
        restoreOrRemove(null);
    }

    /**
     * Releases everything the attack still held without charging it, then restores the outer attack if this was a nested one.
     */
    private static void release(AttackSnapshot snapshot) {
        snapshot.reservedCost = 0L;
        restoreOrRemove(snapshot);
    }

    /**
     * Drops the given snapshot (or the current one when {@code expected} is {@code null}) and restores the outer attack that a
     * nested attack set aside, so a nested {@code Player#attack} can never lose the outer hit's reservation or settlement.
     */
    private static void restoreOrRemove(@Nullable AttackSnapshot expected) {
        if (expected != null && SNAPSHOT.get() != expected) {
            return;
        }
        Deque<AttackSnapshot> stack = SNAPSHOT_STACK.get();
        if (!stack.isEmpty()) {
            SNAPSHOT.set(stack.pop());
            if (stack.isEmpty()) {
                SNAPSHOT_STACK.remove();
            }
        } else {
            SNAPSHOT.remove();
        }
    }

    /**
     * One running {@link #hurtSecondary} call: the exact target and damage source it hurts, whether a native frame is bound
     * to it yet, and whether that frame's own post-damage event already proved a real consumption.
     */
    static final class SecondaryFrame {

        private final LivingEntity target;
        private final DamageSource source;
        private boolean bound;
        private boolean observed;
        private double consumed;

        SecondaryFrame(LivingEntity target, DamageSource source) {
            this.target = target;
            this.source = source;
        }

        boolean applied() {
            return observed && consumed > 0.0D;
        }

        private boolean matches(LivingEntity target, DamageSource source) {
            return this.target == target && this.source == source;
        }

        private void observe(double consumed) {
            if (!observed) {
                observed = true;
                this.consumed = consumed;
            }
        }
    }

    /**
     * One running native {@code LivingEntity#hurt} call of this thread.
     *
     * <p>The frame is the identity of that call: it never holds a settled attack alive (a {@link WeakReference} only), and
     * the {@link LivingDamageEvent.Post} of exactly this call is credited to it, so a repeated hit of the same target with
     * the same damage source instance can never be credited to an outer call.
     */
    public static final class HurtFrame {

        private final LivingEntity target;
        private final DamageSource source;
        @Nullable
        private final WeakReference<AttackSnapshot> attack;
        @Nullable
        private final SecondaryFrame secondary;
        @Nullable
        private LivingDamageEvent.Post event;
        private boolean claimed;

        private HurtFrame(LivingEntity target, DamageSource source, @Nullable AttackSnapshot snapshot,
              @Nullable SecondaryFrame secondary) {
            this.target = target;
            this.source = source;
            this.attack = snapshot == null ? null : new WeakReference<>(snapshot);
            this.secondary = secondary;
        }

        /**
         * {@return the attack that opened this native hurt call, or {@code null} if no attack of this thread was running}.
         */
        @Nullable
        AttackSnapshot attack() {
            return attack == null ? null : attack.get();
        }

        /**
         * {@return whether the bypass of this call was already granted to it}.
         */
        boolean isClaimed() {
            return claimed;
        }

        /**
         * Marks this native call as the one that spends the invulnerability bypass of its attack.
         */
        void claim() {
            claimed = true;
        }

        /**
         * {@return whether this frame still waits for its own post-damage event}.
         *
         * <p>Every native call of this thread has its own frame, so the post of a call always has to be taken from the frame
         * that matches its exact target and source.
         */
        boolean isWaiting() {
            return event == null;
        }

        private boolean matches(LivingEntity target, DamageSource source) {
            return this.target == target && this.source == source;
        }
    }

    /**
     * Bounded, transient record of one primary melee attack.
     *
     * <p>Only one instance exists per thread at any time, so the storage is bounded. The player and target are weak
     * references, the weapon and the damage source are compared by identity, and every claim is settled exactly once.
     */
    static final class AttackSnapshot {

        private final WeakReference<Player> player;
        private final WeakReference<LivingEntity> target;
        private final ItemStack weapon;
        private final int tick;
        /** Whether the swing was fully charged when it was recorded. Only the Temporal Overdrive Unit also acts without it. */
        private final boolean charged;
        private final PhasePenetrationCombat.Plan phasePlan = new PhasePenetrationCombat.Plan();

        @Nullable
        private DamageSource source;
        private float originalDamage;
        private float fissionBase;
        private long amplificationReservation;
        private long reservedCost;
        private long temporalCost;
        private boolean temporalEngaged;
        private boolean temporalPaid;
        private boolean posted;
        private boolean hadWindow;
        private int originalInvulnerableTime;
        /** Number of native hurt calls opened by this attack that are currently running on this thread. */
        private int hurtDepth;
        /** Native hurt call of the attack itself; only its post-damage stage may pay the reserved fee. */
        @Nullable
        private HurtFrame primaryPostFrame;
        /** Whether the post-damage stage that already ran was produced by {@link #primaryPostFrame}. */
        private boolean primaryPostReported;

        private AttackSnapshot(Player player, LivingEntity target, ItemStack weapon, int tick, boolean charged) {
            this.player = new WeakReference<>(player);
            this.target = new WeakReference<>(target);
            this.weapon = weapon;
            this.tick = tick;
            this.charged = charged;
        }

        @Nullable
        Player player() {
            return player.get();
        }

        @Nullable
        LivingEntity target() {
            return target.get();
        }

        ItemStack weapon() {
            return weapon;
        }

        boolean isCharged() {
            return charged;
        }

        @Nullable
        DamageSource source() {
            return source;
        }

        /**
         * {@return the normal primary melee damage of this attack, recorded before any unit added its own bonus}.
         */
        float originalDamage() {
            return originalDamage;
        }

        /**
         * {@return the energy this attack has to keep available for the native attack amplification unit}.
         */
        long amplificationReservation() {
            return amplificationReservation;
        }

        PhasePenetrationCombat.Plan phasePlan() {
            return phasePlan;
        }

        /**
         * Reserves the cost of a unit that has priority over the legacy units.
         *
         * @param cost full cost of the unit for this attack
         */
        void reserve(long cost) {
            if (cost > 0L) {
                reservedCost = cost;
            }
        }

        long temporalCost() {
            return temporalCost;
        }

        boolean isTemporalEngaged() {
            return temporalEngaged;
        }

        void engageTemporal(long cost) {
            temporalEngaged = true;
            temporalCost = cost;
            reserve(cost);
        }

        /**
         * {@return the invulnerability window the target had when this attack was recorded, or {@code 0} if unknown}.
         */
        int originalInvulnerableTime() {
            return originalInvulnerableTime;
        }

        /**
         * {@return whether the target had a running hurt invulnerability window when this attack was recorded}.
         */
        boolean hadWindow() {
            return hadWindow;
        }

        /**
         * Records the running invulnerability window the unit has to break for this attack, once.
         *
         * <p>It is read from the primary target when the attack is recorded, before any hit can touch it, so a re-entrant hit
         * that is evaluated later can restore the very same state of the target.
         *
         * @param invulnerableTime running invulnerability window of the target
         */
        void recordWindow(int invulnerableTime) {
            if (!hadWindow && invulnerableTime > 10) {
                hadWindow = true;
                originalInvulnerableTime = invulnerableTime;
            }
        }

        /**
         * {@return whether this native hurt call is the recorded direct primary hit of this attack}.
         *
         * <p>Used before the incoming damage event fires, so the damage source of this attack is not attached yet and a
         * missing one is accepted. The source entity, the direct entity and the damage type still have to be a direct player
         * attack of the recorded player, which excludes projectiles, mob attacks and secondary effects.
         *
         * @param target entity that is about to be hurt
         * @param source damage source of that hurt call
         */
        boolean matchesHurt(LivingEntity target, DamageSource source) {
            Player attacker = player.get();
            if (attacker == null || posted || attacker.tickCount != tick) {
                return false;
            }
            if (this.target.get() != target || weapon != attacker.getMainHandItem()) {
                return false;
            }
            if (this.source != null && this.source != source) {
                return false;
            }
            return source.is(DamageTypes.PLAYER_ATTACK) && source.getEntity() == attacker && source.getDirectEntity() == attacker;
        }

        boolean isTemporalPaid() {
            return temporalPaid;
        }

        /**
         * {@return whether the post-damage stage of the attack's own native hit already ran}.
         *
         * <p>A raw re-entrant hurt of the same target and source has its own native frame, so its post never sets this flag and
         * the attack it was re-entered from keeps waiting for its own post.
         */
        boolean isPrimaryPostReported() {
            return primaryPostReported;
        }

        /**
         * {@return whether this attack already ran its shared settlement stage}.
         */
        boolean isPosted() {
            return posted;
        }

        /**
         * Marks this attack as settled, so an earlier native hurt call of it that ends later releases its reservation.
         */
        void markSettled() {
            posted = true;
        }

        void markTemporalPaid() {
            temporalPaid = true;
        }

        /**
         * Drops the reservation of this attack, so the following payment can spend the energy it reserved.
         */
        void releaseReservation() {
            reservedCost = 0L;
        }
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof LivingEntity living) {
            CombatTargetState.forget(living);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        CombatTargetState.clear();
    }
}
