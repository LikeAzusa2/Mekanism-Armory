package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules.Kind;
import dev.likeazusa2.mekanismarmory.mixin.OmegaAttributeAccessor;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.jetbrains.annotations.Nullable;

/**
 * Priced maximum-health protection on the real MAX_HEALTH instance of a relevant server wearer.
 * Native mutations use one outer transaction; lower-level field/cache/map changes are validated on reads and tick.
 * Only observed reductions that can fully pay 2 MJ per point are rolled back. Accepted reductions immediately become
 * the new baseline, including failed payments and native equipment/effect/loading changes.
 * Ownership and live instances are weakly referenced. Snapshots are detached native copies made only on change.
 * No getter return is replaced, unrelated attributes are not copied, and no world-wide wearer scan is performed.
 */
public final class PhaseMaxHealthGuard {

    private static final String PHASE_MAX_HEALTH = "phase_max_health";
    /** Energy cost of one prevented maximum-health point. */
    public static final long ENERGY_PER_POINT = 2_000_000L;

    /** Open mutation transactions of the current thread, innermost last. */
    private static final ThreadLocal<Deque<Mutation>> MUTATIONS = ThreadLocal.withInitial(ArrayDeque::new);

    /** Nesting depth of the guard's own {@code replaceFrom} repair on the current thread. */
    private static final ThreadLocal<Integer> REPAIR = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Deque<LivingEntity>> NATIVE = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Map<AttributeInstance, WeakReference<LivingEntity>> OWNERS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<LivingEntity, Observed> OBSERVED = Collections.synchronizedMap(new WeakHashMap<>());

    private PhaseMaxHealthGuard() {
    }

    static boolean isMutating(LivingEntity entity) {
        for (Mutation mutation : MUTATIONS.get()) {
            if (mutation.state.wearer == entity) return true;
        }
        return false;
    }

    /**
     * Opens an attack context for this entity on the current thread.
     *
     * @param entity attacked wearer
     */
    public static void enterAttackContext(LivingEntity entity) {
        OmegaDefense.enterAttackContext(entity);
    }

    /**
     * Closes the innermost attack context. Always paired with {@link #enterAttackContext} in a {@code finally} block.
     */
    public static void exitAttackContext() {
        OmegaDefense.exitAttackContext();
    }

    /** {@return the innermost attack-context entity of the current thread, or {@code null}. */
    @Nullable
    public static LivingEntity contextEntity() {
        return OmegaDefense.attackContextEntity();
    }

    /**
     * {@return whether this attribute instance is the guarded maximum-health instance of the current attack context}.
     *
     * @param instance mutated attribute instance
     */
    public static boolean shouldGuard(AttributeInstance instance) {
        if (instance == null || !instance.getAttribute().is(Attributes.MAX_HEALTH)) {
            return false;
        }
        LivingEntity entity = owner(instance);
        if (entity == null || entity.level() == null || entity.level().isClientSide()) {
            return false;
        }
        if (isNativeChange(entity) || OmegaDefense.lifecycleWrite(entity)) return false;
        if (OmegaDefense.installedCount(entity, Kind.PHASE_ISOLATION) <= 0) {
            return false;
        }
        return OmegaDefense.flag(entity, Kind.PHASE_ISOLATION, PHASE_MAX_HEALTH);
    }

    /**
     * Joins (or opens) the mutation transaction of one attribute instance.
     *
     * <p>A nested mutation of an instance that already owns an open transaction joins that transaction, so the snapshot is the
     * state before the whole outer mutation and the single charge happens when the outer call finishes.
     *
     * @param instance mutated instance
     *
     * @return the transaction handle, or {@code null} when the guard is inactive for this mutation
     */
    @Nullable
    public static Mutation beginMutation(AttributeInstance instance) {
        if (REPAIR.get() > 0 || instance == null) {
            return null;
        }
        Deque<Mutation> open = MUTATIONS.get();
        for (Mutation running : open) {
            if (running.state.instance == instance) {
                running.state.depth++;
                return new Mutation(running.state, false);
            }
        }
        if (!shouldGuard(instance)) {
            return null;
        }
        LivingEntity wearer = owner(instance);
        observe(wearer, instance);
        Mutation mutation = new Mutation(new MutationState(instance, snapshot(instance), wearer), true);
        open.push(mutation);
        return mutation;
    }

    /**
     * Closes a transaction handle and judges the outermost transaction of one instance.
     *
     * @param handle    handle returned by {@link #beginMutation}
     * @param completed whether the hooked mutation returned normally instead of throwing
     */
    public static void endMutation(@Nullable Mutation handle, boolean completed) {
        if (handle == null || handle.ended) {
            return;
        }
        handle.ended = true;
        Deque<Mutation> open = MUTATIONS.get();
        if (!open.isEmpty() && open.peek() == handle) {
            open.pop();
        } else {
            open.remove(handle);
        }
        MutationState state = handle.state;
        state.depth--;
        if (open.isEmpty()) {
            MUTATIONS.remove();
        }
        if (!handle.outermost || state.depth > 0 || !completed) {
            //Only the outermost, normally returned transaction owns the snapshot and the single charge
            return;
        }
        REPAIR.set(REPAIR.get() + 1);
        try {
            rollbackIfReduced(state.wearer, state.instance, state.snapshot);
            accept(state.wearer, state.instance);
        } finally {
            int depth = REPAIR.get() - 1;
            if (depth == 0) REPAIR.remove(); else REPAIR.set(depth);
        }
    }

    /**
     * Snapshots the exact instance so it can be rolled back.
     *
     * @param instance guarded instance
     */
    public static Snapshot snapshot(AttributeInstance instance) {
        AttributeInstance copy = new AttributeInstance(instance.getAttribute(), ignored -> {
        });
        copy.replaceFrom(instance);
        return new Snapshot(copy, instance.getValue());
    }

    @Nullable
    private static LivingEntity owner(AttributeInstance instance) {
        WeakReference<LivingEntity> ref = OWNERS.get(instance);
        LivingEntity wearer = ref == null ? null : ref.get();
        //Never call getAttribute here: AttributeSupplier creates and mutates a new instance before computeIfAbsent
        //has installed it in AttributeMap. Looking it up from a mutator recursively creates that same instance.
        return OmegaIntegrity.relevant(wearer) ? wearer : null;
    }

    public static boolean isNativeChange(LivingEntity wearer) { return NATIVE.get().contains(wearer); }

    public static void enterNativeChange(LivingEntity wearer) {
        //Judge an already pending raw reduction before a legitimate lifecycle operation can accept its result.
        if (OmegaIntegrity.relevant(wearer)) wearer.getMaxHealth();
        NATIVE.get().push(wearer);
    }

    public static void exitNativeChange(LivingEntity wearer) {
        try {
            if (OmegaIntegrity.relevant(wearer)) {
                AttributeInstance instance = wearer.getAttribute(Attributes.MAX_HEALTH);
                if (instance != null) accept(wearer, instance);
            }
        } finally {
            Deque<LivingEntity> stack = NATIVE.get();
            stack.pop();
            if (stack.isEmpty()) NATIVE.remove();
        }
    }

    /** Observe one real instance; only changed structure causes a snapshot allocation. */
    public static void observe(LivingEntity wearer, AttributeInstance instance) {
        if (instance == null || !instance.getAttribute().is(Attributes.MAX_HEALTH)) return;
        if (!OmegaIntegrity.relevant(wearer)) {
            if (wearer != null) OBSERVED.remove(wearer);
            OWNERS.remove(instance);
            return;
        }
        WeakReference<LivingEntity> existing = OWNERS.get(instance);
        if (existing == null || existing.get() != wearer) OWNERS.put(instance, new WeakReference<>(wearer));
        Observed state = OBSERVED.computeIfAbsent(wearer, ignored -> new Observed());
        if (REPAIR.get() > 0 || state.busy || isMutating(wearer)) return;
        state.busy = true;
        try {
            AttributeInstance previous = state.instance == null ? null : state.instance.get();
            if (previous != null && previous != instance) OWNERS.remove(previous);
            OmegaAttributeAccessor raw = (OmegaAttributeAccessor) instance;
            boolean changed = previous != instance || state.snapshot == null || !sameStructure(instance, state.snapshot.copy());
            double value = instance.getValue();
            //A raw base/map write may leave a stale high cache. A forged low cache is also an actual lowering.
            if (changed) value = finiteMinimum(value, raw.armory$calculateValue());
            if (!Double.isFinite(value)) value = 0;
            boolean allowed = isNativeChange(wearer) || OmegaDefense.lifecycleWrite(wearer) || !shouldGuard(instance);
            if (state.snapshot != null && !allowed && value < state.snapshot.value()) {
                raw.armory$cachedValue(value);
                raw.armory$attributeDirty(false);
                rollbackIfReduced(wearer, instance, state.snapshot);
                changed = true;
            } else if (changed && !allowed) {
                raw.armory$cachedValue(value);
                raw.armory$attributeDirty(false);
            }
            double actual = instance.getValue();
            if (changed || state.snapshot == null || Double.compare(actual, state.snapshot.value()) != 0) {
                state.snapshot = snapshot(instance);
                state.instance = new WeakReference<>(instance);
            }
        } finally { state.busy = false; }
    }

    /** Entry for a bound native getValue; unowned, ordinary attributes are constant-time no-ops. */
    public static void observe(AttributeInstance instance) {
        WeakReference<LivingEntity> ref = OWNERS.get(instance);
        if (ref != null) observe(ref.get(), instance);
    }

    private static double finiteMinimum(double first, double second) {
        return Double.isFinite(first) && Double.isFinite(second) ? Math.min(first, second) : 0;
    }

    private static boolean sameStructure(AttributeInstance actual, AttributeInstance saved) {
        OmegaAttributeAccessor a = (OmegaAttributeAccessor) actual, b = (OmegaAttributeAccessor) saved;
        return Double.doubleToLongBits(a.armory$rawBase()) == Double.doubleToLongBits(b.armory$rawBase())
              && a.armory$modifiers().equals(b.armory$modifiers())
              && a.armory$permanent().equals(b.armory$permanent())
              && a.armory$operations().equals(b.armory$operations());
    }

    private static void accept(LivingEntity wearer, AttributeInstance instance) {
        if (!OmegaIntegrity.relevant(wearer)) return;
        Observed state = OBSERVED.computeIfAbsent(wearer, ignored -> new Observed());
        boolean busy = state.busy;
        state.busy = true;
        try {
            AttributeInstance previous = state.instance == null ? null : state.instance.get();
            double value = instance.getValue();
            if (previous != instance || state.snapshot == null || Double.compare(value, state.snapshot.value()) != 0
                  || !sameStructure(instance, state.snapshot.copy())) {
                state.instance = new WeakReference<>(instance);
                state.snapshot = snapshot(instance);
            }
        }
        finally { state.busy = busy; }
    }

    static void forget(LivingEntity wearer) {
        Observed state = OBSERVED.remove(wearer);
        if (state != null && state.instance != null) OWNERS.remove(state.instance.get());
    }

    static void clear() {
        OBSERVED.clear();
        OWNERS.clear();
        NATIVE.remove();
    }

    private static final class Observed {
        WeakReference<AttributeInstance> instance;
        Snapshot snapshot;
        boolean busy;
    }

    /**
     * Rolls the exact instance back when a mutation lowered the maximum health, paying for the real prevented points.
     *
     * @param wearer   context wearer
     * @param instance guarded instance
     * @param snapshot pre-mutation snapshot
     *
     * @return {@code true} if the mutation was prevented and paid for, {@code false} if it was allowed to stand
     */
    public static boolean rollbackIfReduced(LivingEntity wearer, AttributeInstance instance, Snapshot snapshot) {
        if (wearer == null || instance == null || snapshot == null) {
            return false;
        }
        double value = instance.getValue();
        if (!Double.isFinite(value)) value = 0;
        double prevented = snapshot.value() - value;
        if (!(prevented > 1.0E-6D) || !Double.isFinite(prevented)) {
            //A no-op, an increase or a foreign modification already undone: nothing to prevent and nothing to charge
            return false;
        }
        //The whole mutation is priced by its real prevented fraction, never by a rounded-up point count
        long cost = (long) Math.ceil(prevented * (double) ENERGY_PER_POINT - 1.0E-6D);
        if (cost <= 0L) {
            return false;
        }
        if (!OmegaEnergy.pay(wearer, EquipmentSlot.LEGS, cost, true)) {
            //The full prepaid price is unaffordable: the reduction stands
            return false;
        }
        repair(instance, snapshot.copy());
        return true;
    }

    /** Applies the snapshot under the repair marker, so the guard never observes its own write. */
    private static void repair(AttributeInstance instance, AttributeInstance copy) {
        Integer depth = REPAIR.get();
        REPAIR.set(depth + 1);
        try {
            instance.replaceFrom(copy);
        } finally {
            int remaining = REPAIR.get() - 1;
            if (remaining <= 0) {
                REPAIR.remove();
            } else {
                REPAIR.set(remaining);
            }
        }
    }

    /**
     * One handle of a mutation transaction.
     *
     * <p>Nested handles join the outermost transaction; only the outermost handle judges and repairs, exactly once, and only
     * when its hooked call returned normally.
     */
    public static final class Mutation {
        private final MutationState state;
        private final boolean outermost;
        private boolean ended;

        private Mutation(MutationState state, boolean outermost) {
            this.state = state;
            this.outermost = outermost;
        }
    }

    /** The outermost state of one instance transaction. */
    private static final class MutationState {
        private final AttributeInstance instance;
        private final Snapshot snapshot;
        @Nullable
        private final LivingEntity wearer;
        private int depth = 1;

        private MutationState(AttributeInstance instance, Snapshot snapshot, @Nullable LivingEntity wearer) {
            this.instance = instance;
            this.snapshot = snapshot;
            this.wearer = wearer;
        }
    }

    /** Immutable snapshot of an attribute instance's exact state and value. */
    public record Snapshot(AttributeInstance copy, double value) {
    }
}
