package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaShieldState;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaData;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules.Kind;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.WeakHashMap;
import mekanism.api.gear.IModule;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * Server-side Omega defense pipeline.
 *
 * <h2>One incoming hit</h2>
 * The complete order of one hit is
 * <b>prepaid cap &rarr; phase &rarr; persisted shield &rarr; Omega ordinary share &rarr; anchor</b>:
 * <ul>
 *     <li>{@link CapLayer} clamps a hit to the selected Event Horizon damage cap for a fully prepaid tier price,</li>
 *     <li>{@link PhaseLayer} saves the selected isolation fraction at {@value #PHASE_ENERGY_PER_POINT} J per point,</li>
 *     <li>{@link ShieldPools} spends the stored core pool first and then the module pool, one point per damage point,</li>
 *     <li>{@link OrdinaryLayer} absorbs 15/40/30/15 percent per worn Omega piece at {@value #ORDINARY_ENERGY_PER_POINT} J per point,</li>
 *     <li>{@link AnchorLayer} only acts on a transaction that really ends lethal.</li>
 * </ul>
 *
 * <h2>Budget, reservation and the final decision</h2>
 * The cap, phase and ordinary share all spend the same live Joules, so the whole hit runs against one {@link DefensePlan}. When
 * a side-effect-free simulation finds that the saving chain still leaves lethal damage, an eligible affordable anchor's
 * {@value #ANCHOR_COST} J price is reserved before the layers run. A saving chain that already prevents death uses its normal
 * budget instead, so inexpensive absorption does not force an anchor payment. The anchor itself is only
 * offered by the final lethal health write ({@link #handleHealthWrite(LivingEntity, float)}), by {@code die} and by an identified
 * combat removal. That is the only place the real post-armour/post-absorption result is known, so a hit that armour, magic or
 * absorption already turns into a nonlethal result is never charged and never cancelled.
 *
 * <h2>Attack frames</h2>
 * One native {@code hurt} call is one {@link HitFrame}, opened by the hurt wrapper and closed in its {@code finally} block. The
 * frame owns the exact source, the exact positive pre-hit health and the single paid flag of that attack, so the health write,
 * the death and the removal of the same invocation share one charge while two independent hits - even two hits that reuse the
 * same {@link DamageSource} object - are two frames and cost twice. Nothing is cached per tick or keyed on the source identity.
 * A direct operation outside every frame creates its own one-shot transaction from the live health at that instant; it never
 * reuses an earlier frame or an earlier tick.
 *
 * <h2>Finite, real payments</h2>
 * Every payment goes through {@link OmegaEnergy#pay} on the actual current native containers, all-or-nothing. No layer grants
 * blanket immunity: each layer only removes the damage it can really pay for, and a hit whose energy is gone passes through.
 */
public final class OmegaDefense {

    /** Energy cost of one point of phase-saved damage. */
    public static final long PHASE_ENERGY_PER_POINT = 200_000L;
    /** Energy cost of one point of Omega ordinary armor absorption. */
    public static final long ORDINARY_ENERGY_PER_POINT = 25_000L;
    /** Energy cost of one independently confirmed anchor prevention. */
    public static final long ANCHOR_COST = 64_000_000L;
    /** Energy cost of one regenerated shield point. */
    public static final long SHIELD_REGEN_ENERGY_PER_POINT = 10_000L;
    /** Delay in ticks after a valid damage before shield regeneration resumes. */
    public static final int SHIELD_RECOVERY_DELAY = 100;
    /** Core shield pool capacity on an exact worn full set. */
    public static final double CORE_CAPACITY = 1_000.0D;

    /** Per-entity transient state for once-per-tick shield maintenance. */
    private static final Map<LivingEntity, WearerState> WEARERS = new WeakHashMap<>();

    /** Attack frames of the current thread, innermost first. */
    private static final ThreadLocal<Deque<HitFrame>> HITS = ThreadLocal.withInitial(ArrayDeque::new);

    /** Attack-context entities of the current thread for the maximum-health guard, innermost first. */
    private static final ThreadLocal<Deque<LivingEntity>> CONTEXT = ThreadLocal.withInitial(ArrayDeque::new);

    /** Entities whose exact native {@code actuallyHurt} health-write calls are running, innermost first. */
    private static final ThreadLocal<Deque<LivingEntity>> NATIVE_WRITES = ThreadLocal.withInitial(ArrayDeque::new);

    /** Nesting depth of the guard's own health write of the current thread. */
    private static final ThreadLocal<Integer> SUPPRESSED_WRITES = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Deque<LivingEntity>> LIFECYCLE_WRITES = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<LivingEntity>> APPROVED_WRITES = ThreadLocal.withInitial(ArrayDeque::new);

    private OmegaDefense() {
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Public contract
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Runs the once-per-entity-tick maintenance: shield regeneration and capacity clipping.
     *
     * <p>Invoked from the entity tick hook. It is idempotent for one entity inside one tick, so a defense entry point that calls
     * it defensively cannot double-regenerate the pools: the clock is the wearer's own native tick counter, which the entity
     * tick event advances exactly once per tick.
     *
     * @param entity wearer
     */
    public static void tick(LivingEntity entity) {
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return;
        }
        ItemStack chest = entity.getItemBySlot(EquipmentSlot.CHEST);
        if (!OmegaArmorItem.isOmega(chest)) {
            return;
        }
        WearerState state = WEARERS.computeIfAbsent(entity, key -> new WearerState());
        if (state.lastTick == entity.tickCount) {
            return;
        }
        state.lastTick = entity.tickCount;
        OmegaShieldState shield = shieldState(entity);
        OmegaShieldState updated = ShieldPools.tick(entity);
        if (!updated.equals(shield)) {
            writeShield(entity, chest, updated);
        }
    }

    /**
     * Opens the attack frame of one native {@code hurt} call.
     *
     * <p>Called by the hurt wrapper before the original method runs and closed in its {@code finally} block, so the frame
     * encloses the whole native hit: the damage event, the armour/magic/absorption reductions, the final health write and the
     * death. The incoming-damage listener must <b>not</b> open a second frame for that hit; it simply uses the frame that is
     * already running.
     *
     * @param entity  wearer being hurt
     * @param source  exact damage source of this native call
     */
    public static HitScope openNativeHit(LivingEntity entity, @Nullable DamageSource source) {
        HitScope scope = beginFrame(entity, source);
        if (scope.frame != null) scope.frame.nativeHit = true;
        return scope;
    }

    /**
     * Opens an explicit attack frame for one of our own direct combat or test contexts.
     *
     * <p>The returned scope must be closed in a {@code finally} block. While it is open, the health write, death and removal
     * routes of that one operation share a single anchor charge, exactly like the routes of a native hit.
     *
     * @param entity wearer of this operation
     * @param source exact source of the operation, or {@code null} for an unsourced direct operation
     */
    public static HitScope beginFrame(LivingEntity entity, @Nullable DamageSource source) {
        if (entity == null || entity.level() == null || entity.level().isClientSide() || !hasAnyOmegaPiece(entity)) {
            return HitScope.NONE;
        }
        HitFrame frame = new HitFrame(entity, source, positiveHealth(entity));
        HITS.get().push(frame);
        CONTEXT.get().push(entity);
        return new HitScope(frame);
    }

    /** Joins the actual attack, or owns one bounded standalone operation. */
    static HitScope joinFrame(LivingEntity entity) {
        return currentFrame(entity) == null ? beginFrame(entity, null) : HitScope.NONE;
    }

    /** Before reading a possibly raw-corrupted health slot, own the observed live state of this same operation. */
    static HitScope joinObservedFrame(LivingEntity entity, float observedHealth) {
        if (currentFrame(entity) != null || !Float.isFinite(observedHealth) || observedHealth <= 0) return HitScope.NONE;
        HitFrame frame = new HitFrame(entity, null, observedHealth);
        HITS.get().push(frame);
        CONTEXT.get().push(entity);
        return new HitScope(frame);
    }

    /**
     * Handles one {@code setHealth} call and decides what really reaches the entity health slot.
     *
     * <ul>
     *     <li>the exact native {@code actuallyHurt} write bypasses phase isolation because the saving layers already ran;</li>
     *     <li>a direct reduction outside that native write is isolated by {@code phase_direct} at its finite
     *     {@value #PHASE_ENERGY_PER_POINT} J point price, including a direct lethal reduction;</li>
     *     <li>any remaining lethal write is offered to the anchor; a prevention restores the frame's exact pre-hit health,</li>
     *     <li>an increase, a repeated value and the guard's own restoration pass untouched.</li>
     * </ul>
     *
     * <p>Nothing here mutates an attribute or an invulnerability timer: a direct write, a direct death and a refused anchor
     * payment leave the maximum-health attribute and the i-frame fields exactly as they were.
     *
     * @param entity    wearer being written
     * @param requested requested health value
     */
    public static HealthWrite handleHealthWrite(LivingEntity entity, float requested) {
        if (!OmegaIntegrity.relevant(entity)) {
            return HealthWrite.allow(requested);
        }
        return handleHealthChange(entity, requested, entity.getHealth());
    }

    /** The same priced decision for a raw slot whose pre-write value was observed before the mutation. */
    static HealthWrite handleHealthChange(LivingEntity entity, float requested, float current) {
        if (healthWriteBypassed(entity)) {
            return HealthWrite.allow(requested);
        }
        //Invalid damage is a finite attempt to remove the currently owned health, never a NaN comparison loophole.
        //If no defense can pay, zero is committed rather than leaving an immortal NaN in the native health slot.
        if (!Float.isFinite(requested)) {
            if (!flag(entity, Kind.PHASE_ISOLATION, "phase_direct")
                  && !(AnchorLayer.hasAnchor(entity) && AnchorLayer.categoryEnabled(entity, null))) {
                return HealthWrite.allow(requested);
            }
            requested = 0;
        }
        if (!Float.isFinite(current) || current <= 0) return HealthWrite.allow(requested);
        if (!(requested < current)) {
            return HealthWrite.allow(requested);
        }
        if (NATIVE_WRITES.get().contains(entity)) {
            return requested <= 0 ? lethalWrite(entity, requested, current) : HealthWrite.allow(requested);
        }
        HealthWrite isolated = phaseDirectWrite(entity, Math.max(0, requested), current);
        return isolated.requested() <= 0 ? lethalWrite(entity, isolated.requested(), current) : isolated;
    }

    /** Scoped approved writes also cover nested DataItem writes; not a time-based immunity. */
    public static void enterApprovedHealthWrite(LivingEntity entity) {
        APPROVED_WRITES.get().push(entity);
    }

    public static void exitApprovedHealthWrite() {
        Deque<LivingEntity> stack = APPROVED_WRITES.get();
        stack.pop();
        if (stack.isEmpty()) APPROVED_WRITES.remove();
    }

    static boolean lifecycleWrite(LivingEntity entity) {
        return LIFECYCLE_WRITES.get().contains(entity);
    }

    static boolean healthWriteBypassed(LivingEntity entity) {
        return isWriteSuppressed() || APPROVED_WRITES.get().contains(entity) || lifecycleWrite(entity) || PhaseMaxHealthGuard.isMutating(entity)
              || PhaseMaxHealthGuard.isNativeChange(entity);
    }

    public static void enterLifecycleWrite(LivingEntity entity) {
        LIFECYCLE_WRITES.get().push(entity);
    }

    public static void exitLifecycleWrite() {
        Deque<LivingEntity> stack = LIFECYCLE_WRITES.get();
        stack.pop();
        if (stack.isEmpty()) LIFECYCLE_WRITES.remove();
    }

    /** {@return whether the current thread is inside a native {@code actuallyHurt} health write}. */
    public static boolean isNativeHurtWrite() {
        return !NATIVE_WRITES.get().isEmpty();
    }

    /** Marks the beginning of a native {@code actuallyHurt} health write on the current thread. */
    public static void enterNativeHurtWrite(LivingEntity entity) {
        NATIVE_WRITES.get().push(entity);
    }

    /** Marks the end of a native {@code actuallyHurt} health write on the current thread. */
    public static void exitNativeHurtWrite() {
        Deque<LivingEntity> stack = NATIVE_WRITES.get();
        stack.pop();
        if (stack.isEmpty()) NATIVE_WRITES.remove();
    }

    /**
     * Handles a death of the wearer.
     *
     * <p>Inside a running attack frame this shares the frame's paid flag, so the death route of an attack whose health write was
     * already prevented costs nothing. Outside every frame the operation owns its own transaction: it restores the exact health
     * that was live when {@code die} was entered, and it refuses to charge when no positive health can be restored.
     *
     * @param entity wearer that is dying
     * @param source damage source of that death, or {@code null} for a source-less death
     *
     * @return {@code true} if the anchor paid and the death must be vetoed
     */
    public static boolean preventDeath(LivingEntity entity, @Nullable DamageSource source) {
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return false;
        }
        HitFrame frame = currentFrame(entity);
        if (frame != null) {
            if (frame.paid) {
                AnchorLayer.restore(entity, frame.restoreHealth(entity));
                return true;
            }
            DamageSource effective = frame.source != null ? frame.source : source;
            if (!AnchorLayer.hasAnchor(entity) || !AnchorLayer.categoryEnabled(entity, effective)) {
                return false;
            }
            if (!AnchorLayer.pay(entity)) {
                return false;
            }
            frame.paid = true;
            AnchorLayer.restore(entity, frame.restoreHealth(entity));
            return true;
        }
        float preHealth = positiveHealth(entity);
        if (!(preHealth > 0.0F)) {
            //A direct death of an entity that already owns no positive health has no transaction to restore
            return false;
        }
        if (!AnchorLayer.hasAnchor(entity) || !AnchorLayer.categoryEnabled(entity, source)) {
            return false;
        }
        if (!AnchorLayer.pay(entity)) {
            return false;
        }
        AnchorLayer.restore(entity, preHealth);
        return true;
    }

    /**
     * Handles a lethal execution attempt of the wearer, such as our own Quantum verdict.
     *
     * <p>Called before the caller writes the lethal health or forces the death, so a refusal keeps the caller's own
     * unconfirmed/rejected and refund semantics untouched.
     *
     * @param entity wearer whose execution is being attempted
     * @param source exact source of that execution, or {@code null} for a direct death
     *
     * @return {@code true} if the anchor paid and the lethal operation must be vetoed
     */
    public static boolean preventExecution(LivingEntity entity, @Nullable DamageSource source) {
        return preventDeath(entity, source);
    }

    /**
     * Handles an identified combat removal of the wearer.
     *
     * <p>Only the {@code anchor_removal} flag is consulted, for a live wearer in either an attack or a standalone destructive removal.
     * Health, death and removal routes in that frame share one payment; an independent frame pays independently. A normal
     * logout, dimension change and chunk unload never reach this method. Removal of an already dying wearer passes. A previous attack never grants a timed removal-immunity window.
     *
     * @param entity wearer that is being removed
     *
     * @return {@code true} if the anchor paid and the removal must be vetoed
     */
    public static boolean preventRemoval(LivingEntity entity) {
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return false;
        }
        HitFrame frame = currentFrame(entity);
        if (!AnchorLayer.removalEnabled(entity) || entity.isDeadOrDying()) {
            return false;
        }
        //A standalone destructive removal is its own transaction, not a cached combat window.
        if (frame != null && frame.paid) return true;
        if (!AnchorLayer.pay(entity)) {
            return false;
        }
        if (frame != null) frame.paid = true;
        return true;
    }

    /**
     * {@return the persisted shield state of the wearer, or {@link OmegaShieldState#EMPTY} when the chest is not Omega}.
     *
     * @param entity wearer
     */
    public static OmegaShieldState shieldState(LivingEntity entity) {
        if (entity == null) {
            return OmegaShieldState.EMPTY;
        }
        ItemStack chest = entity.getItemBySlot(EquipmentSlot.CHEST);
        if (!OmegaArmorItem.isOmega(chest)) {
            return OmegaShieldState.EMPTY;
        }
        OmegaShieldState state = chest.get(ArmoryOmegaData.SHIELD);
        return state == null ? OmegaShieldState.EMPTY : state;
    }

    /** {@return the current module shield capacity of the wearer (0 without an enabled Event Horizon Unit)}. */
    public static double moduleCapacity(LivingEntity entity) {
        return ShieldPools.moduleCapacity(entity);
    }

    /** {@return the current core shield capacity of the wearer (only on an exact full set), or 0}. */
    public static double coreCapacity(LivingEntity entity) {
        return ShieldPools.coreCapacity(entity);
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Attack-context API for the maximum-health guard
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Opens an attack context for this entity on the current thread.
     *
     * <p>The hurt wrapper opens this together with the frame. Our own combat hooks and tests use it directly when they mutate a
     * wearer's maximum health outside a hit; it never grants a permanent maximum-health lock.
     *
     * @param entity attacked wearer
     */
    public static void enterAttackContext(LivingEntity entity) {
        if (entity != null) {
            CONTEXT.get().push(entity);
        }
    }

    /** Closes the innermost attack context. Always paired with {@link #enterAttackContext} in a {@code finally} block. */
    public static void exitAttackContext() {
        Deque<LivingEntity> stack = CONTEXT.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
        if (stack.isEmpty()) {
            CONTEXT.remove();
        }
    }

    /** {@return the innermost attack-context entity of the current thread, or {@code null}. */
    @Nullable
    public static LivingEntity attackContextEntity() {
        Deque<LivingEntity> stack = CONTEXT.get();
        return stack.isEmpty() ? null : stack.peek();
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Incoming damage pipeline
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Applies the saving layers to one incoming hit and returns the residual damage.
     *
     * <p>No lethality is decided here: the amount this method returns is still reduced by the native armour, enchantment and
     * absorption of the hit, and the anchor only decides at the final health write. Its price is reserved only when a
     * side-effect-free simulation of the saving chain still leaves lethal damage. Native player hits complete the Omega
     * ordinary shares alongside native Meka absorption, against the same post-shield input amount.
     *
     * @param entity wearer
     * @param source damage source
     * @param amount incoming damage
     *
     * @return the damage the native path must still apply
     */
    public static float absorbIncoming(LivingEntity entity, DamageSource source, float amount) {
        if (entity == null || entity.level() == null || entity.level().isClientSide() || !(amount > 0.0F)) {
            return amount;
        }
        if (!hasAnyOmegaPiece(entity)) {
            return amount;
        }
        HitScope directScope = currentFrame(entity) == null ? beginFrame(entity, source) : null;
        try {
            if (OmegaArmorItem.isOmega(entity.getItemBySlot(EquipmentSlot.CHEST))) {
                writeShield(entity, shieldState(entity).withRecoveryDelay(SHIELD_RECOVERY_DELAY));
            }
            DefensePlan plan = DefensePlan.forHit(entity);
            if (AnchorLayer.hasAnchor(entity) && AnchorLayer.categoryEnabled(entity, source) && AnchorLayer.canPay(entity)
                  && savingChainRemainsLethal(entity, source, amount)) {
                //Keep the anchor affordable for the final write without skipping a layer that can still save damage
                plan.reserve(EquipmentSlot.CHEST, ANCHOR_COST);
            }
            float remaining = CapLayer.absorb(entity, source, amount, 0L, plan);
            remaining = PhaseLayer.absorb(entity, source, remaining, plan);
            remaining = ShieldPools.absorb(entity, remaining);
            HitFrame frame = currentFrame(entity);
            if (entity instanceof Player && frame != null && frame.nativeHit) {
                //Native Meka and Omega ordinary shares must use the same post-shield base, not multiply residuals.
                frame.plan = plan;
            } else {
                remaining = OrdinaryLayer.absorb(entity, source, remaining, plan);
            }
            return Math.max(0.0F, remaining);
        } finally {
            if (directScope != null) {
                directScope.close();
            }
        }
    }

    private static boolean savingChainRemainsLethal(LivingEntity entity, DamageSource source, float amount) {
        DefensePlan simulation = DefensePlan.forHit(entity);
        float residual = CapLayer.simulate(entity, source, amount, simulation);
        residual = PhaseLayer.simulate(entity, source, residual, simulation);
        residual = ShieldPools.simulate(entity, residual);
        residual = OrdinaryLayer.simulate(entity, source, residual, simulation);
        return NativeMitigation.healthDamage(entity, source, residual) >= entity.getHealth();
    }

    /** Completes the native Meka absorption pass with additive Omega shares of its same input amount. */
    public static float withNativeAbsorption(Player player, DamageSource source, float amount, float nativeRatio) {
        if (!(amount > 0) || nativeRatio >= 1 || !hasAnyOmegaPiece(player)) return nativeRatio;
        HitFrame frame = currentFrame(player);
        DefensePlan plan = frame != null && frame.plan != null ? frame.plan : DefensePlan.forHit(player);
        plan.refresh(player);
        float remaining = OrdinaryLayer.absorb(player, source, amount, amount * Math.max(0, 1 - nativeRatio), plan);
        return Math.max(nativeRatio, Math.min(1, (amount - remaining) / amount));
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Health-write routes
    // -----------------------------------------------------------------------------------------------------------------

    /** Handles the lethal branch of a health write. */
    private static HealthWrite lethalWrite(LivingEntity entity, float requested, float priorHealth) {
        HitFrame frame = currentFrame(entity);
        if (frame != null && frame.paid) {
            //Another route of this same invocation already bought the prevention
            AnchorLayer.restore(entity, frame.restoreHealth(entity));
            return HealthWrite.prevent(requested);
        }
        float preHealth = frame != null ? frame.restoreHealth(entity) : priorHealth;
        if (!(preHealth > 0.0F)) {
            return HealthWrite.allow(requested);
        }
        DamageSource source = frame == null ? null : frame.source;
        if (!AnchorLayer.hasAnchor(entity) || !AnchorLayer.categoryEnabled(entity, source)) {
            return HealthWrite.allow(requested);
        }
        if (!AnchorLayer.pay(entity)) {
            return HealthWrite.allow(requested);
        }
        if (frame != null) {
            frame.paid = true;
        }
        AnchorLayer.restore(entity, preHealth);
        return HealthWrite.prevent(requested);
    }

    /** Applies finite {@code phase_direct} isolation before deciding whether a direct health reduction remains lethal. */
    private static HealthWrite phaseDirectWrite(LivingEntity entity, float requested, float current) {
        double fraction = PhaseLayer.directFraction(entity);
        if (!(fraction > 0.0D)) {
            return HealthWrite.allow(requested);
        }
        double reduction = (double) current - (double) requested;
        if (!(reduction > 0.0D)) {
            return HealthWrite.allow(requested);
        }
        boolean shared = OmegaArmorItem.fullSet(entity);
        long available = OmegaEnergy.available(entity, EquipmentSlot.LEGS, shared);
        double desired = reduction * fraction;
        double saved = Math.min(desired, (double) available / (double) PHASE_ENERGY_PER_POINT);
        if (!(saved > 0.0D)) {
            return HealthWrite.allow(requested);
        }
        long cost = (long) Math.ceil(saved * (double) PHASE_ENERGY_PER_POINT);
        if (cost <= 0L || !OmegaEnergy.pay(entity, EquipmentSlot.LEGS, cost, shared)) {
            return HealthWrite.allow(requested);
        }
        float isolated = (float) Math.max(0, (double) current - (reduction - saved));
        return HealthWrite.allow(isolated);
    }

    /**
     * Writes health on behalf of the defense itself, bypassing every Omega write handler.
     *
     * <p>Used only for the exact restoration of a prevented transaction, so the restoration can never be re-charged or
     * re-isolated.
     */
    public static void writeHealthDurably(LivingEntity entity, float health) {
        Integer depth = SUPPRESSED_WRITES.get();
        SUPPRESSED_WRITES.set(depth + 1);
        try {
            entity.setHealth(health);
        } finally {
            int remaining = SUPPRESSED_WRITES.get() - 1;
            if (remaining <= 0) {
                SUPPRESSED_WRITES.remove();
            } else {
                SUPPRESSED_WRITES.set(remaining);
            }
        }
    }

    private static boolean isWriteSuppressed() {
        return SUPPRESSED_WRITES.get() > 0;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Shared helpers
    // -----------------------------------------------------------------------------------------------------------------

    /** Drops the transient per-entity state of one entity; only memory is touched, never a persisted value. */
    public static void forget(@Nullable LivingEntity entity) {
        if (entity != null) {
            WEARERS.remove(entity);
            OmegaIntegrity.forget(entity);
            PhaseMaxHealthGuard.forget(entity);
        }
    }

    /** Drops every transient per-entity state; the persisted shield components are untouched. */
    public static void clearTransient() {
        WEARERS.clear();
        OmegaIntegrity.clear();
        PhaseMaxHealthGuard.clear();
        HITS.remove();
        CONTEXT.remove();
        NATIVE_WRITES.remove();
        SUPPRESSED_WRITES.remove();
        LIFECYCLE_WRITES.remove();
        APPROVED_WRITES.remove();
    }

    /** {@return whether any worn slot is an Omega armor piece}. */
    static boolean hasAnyOmegaPiece(LivingEntity entity) {
        for (EquipmentSlot slot : OmegaArmorItem.ARMOR_SLOTS) {
            if (OmegaArmorItem.isOmega(entity.getItemBySlot(slot))) {
                return true;
            }
        }
        return false;
    }

    /** {@return the enabled installed module of this kind on the wearer, or {@code null}}. */
    @Nullable
    static IModule<?> enabledModule(LivingEntity entity, Kind kind) {
        if (entity == null || !ArmoryOmegaModules.enabled(entity, kind)) {
            return null;
        }
        return ArmoryOmegaModules.installed(entity, kind);
    }

    /** {@return the installed count of the enabled module of this kind, or 0}. */
    static int installedCount(LivingEntity entity, Kind kind) {
        IModule<?> module = enabledModule(entity, kind);
        return module == null ? 0 : module.getInstalledCount();
    }

    /** {@return the configured number of this key on the enabled module, or 0}. */
    static double number(LivingEntity entity, Kind kind, String key) {
        return ArmoryOmegaModules.number(entity, kind, key);
    }

    /** {@return the configured flag of this key on the enabled module, or false}. */
    static boolean flag(LivingEntity entity, Kind kind, String key) {
        return ArmoryOmegaModules.flag(entity, kind, key);
    }

    /** Writes the shield state to an Omega chest piece, removing the component when it is the empty state. */
    static void writeShield(LivingEntity entity, ItemStack chest, OmegaShieldState state) {
        if (!OmegaArmorItem.isOmega(chest)) {
            return;
        }
        if (state.equals(OmegaShieldState.EMPTY)) {
            chest.remove(ArmoryOmegaData.SHIELD);
        } else {
            chest.set(ArmoryOmegaData.SHIELD, state);
        }
    }

    /** Writes the shield state to the wearer's chest piece. */
    static void writeShield(LivingEntity entity, OmegaShieldState state) {
        writeShield(entity, entity.getItemBySlot(EquipmentSlot.CHEST), state);
    }

    /** {@return the positive finite live health of this entity, or 0}. */
    private static float positiveHealth(LivingEntity entity) {
        float health = entity.getHealth();
        return health > 0.0F && Float.isFinite(health) ? health : 0.0F;
    }

    /** {@return the innermost open attack frame of this entity on the current thread, or {@code null}. */
    @Nullable
    private static HitFrame currentFrame(LivingEntity entity) {
        for (HitFrame frame : HITS.get()) {
            if (!frame.closed && frame.entity == entity) {
                return frame;
            }
        }
        return null;
    }

    /** One running native or explicit attack frame of the current thread. */
    private static final class HitFrame {
        private final LivingEntity entity;
        @Nullable
        private final DamageSource source;
        private final float preHealth;
        private boolean paid;
        private boolean closed;
        private boolean nativeHit;
        @Nullable private DefensePlan plan;

        private HitFrame(LivingEntity entity, @Nullable DamageSource source, float preHealth) {
            this.entity = entity;
            this.source = source;
            this.preHealth = preHealth;
        }

        /** {@return the exact health this transaction started from, or the live health when it started at zero}. */
        private float restoreHealth(LivingEntity wearer) {
            if (preHealth > 0.0F && Float.isFinite(preHealth)) {
                return preHealth;
            }
            return positiveHealth(wearer);
        }
    }

    /**
     * Scope of one explicit attack frame.
     *
     * <p>Closing is idempotent and always pops exactly the frame that was opened, even when a listener throws, so no stale frame
     * can leak into a later operation on the same thread.
     */
    public static final class HitScope implements AutoCloseable {
        private static final HitScope NONE = new HitScope(null);

        @Nullable
        private final HitFrame frame;
        private boolean closed;

        private HitScope(@Nullable HitFrame frame) {
            this.frame = frame;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            HitFrame current = frame;
            if (current == null) {
                return;
            }
            current.closed = true;
            Deque<HitFrame> stack = HITS.get();
            if (!stack.isEmpty() && stack.peek() == current) {
                stack.pop();
            } else {
                stack.remove(current);
            }
            if (stack.isEmpty()) {
                HITS.remove();
            }
            Deque<LivingEntity> context = CONTEXT.get();
            if (!context.isEmpty() && context.peek() == current.entity) {
                context.pop();
            } else {
                context.remove(current.entity);
            }
            if (context.isEmpty()) {
                CONTEXT.remove();
            }
        }
    }

    /** Result of one health-write decision. */
    public record HealthWrite(boolean prevented, float requested) {

        /** {@return a decision that lets the write through with this exact value}. */
        public static HealthWrite allow(float requested) {
            return new HealthWrite(false, requested);
        }

        /** {@return a decision that refuses the write entirely}. */
        public static HealthWrite prevent(float requested) {
            return new HealthWrite(true, requested);
        }
    }

    /** Per-entity transient state. */
    private static final class WearerState {
        private long lastTick = Long.MIN_VALUE;
    }
}
