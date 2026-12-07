package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.NuclearDamageUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;
import mekanism.api.gear.IModule;
import mekanism.api.radiation.IRadiationManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * Combat integration for the Nuclear Damage Unit.
 *
 * <p>A paid primary melee hit with an active heal suppression and/or drain component infects the target for a fixed 200 tick
 * window. Inside that window the target heals less and carries one transient, Armory-named {@code MAX_HEALTH}
 * {@code ADD_VALUE} modifier that shaves part of the <em>shared initial</em> maximum health off per hit. The initial maximum
 * health always comes from {@link CombatTargetState}, which the dispatcher queries before any unit touches the attribute, so
 * no hit is ever scaled by the already reduced {@code getMaxHealth()}.
 *
 * <p>Damage is untouched: the modifier is applied after the vanilla hit has fully resolved, health is only ever clamped
 * downwards to the new maximum, and nothing is ever killed through {@code setHealth}. Expiry, death, level change and server
 * stop all drop the window and its modifier; healing is never granted back for free.
 *
 * <p>The same paid hit also calls Mekanism's native {@link IRadiationManager#radiate(LivingEntity, double)} exactly once, so
 * the target receives the configured entity dose through the native capability. Shielding, the global radiation enable
 * switch, a player target's playing mode and the native decay/save lifetime stay owned by Mekanism and are independent of
 * the 200 tick suppression/drain window below.
 *
 * <p>State is per target entity, so several weapons and attackers share one accumulated drain and one cap. Within a window
 * the highest paid cap and the highest paid heal suppression win: a lower tier hit refreshes the 200 ticks without weakening
 * an already stronger infection, and a later higher tier hit raises the cap for the rest of the window. A new window starts
 * from scratch.
 *
 * <p>The window lives in a {@link WeakHashMap} keyed by the target entity and is dropped from that entity's own
 * {@link EntityTickEvent.Post}, so no global per-tick scan of all loaded entities is needed and no strong reference to a
 * stale entity survives. Only the server side ever touches the map.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class NuclearDamageCombat {

    /**
     * Name of the single native {@code MAX_HEALTH} modifier this unit owns on an infected target. It is transient, so it is
     * never written to entity data and a reload of the world simply ends the effect.
     */
    public static final ResourceLocation MAX_HEALTH_MODIFIER = MekanismArmory.id("nuclear_damage_unit_max_health");

    /**
     * Active infection windows, keyed weakly by the target so a removed entity cannot be kept alive by this map.
     */
    private static final Map<LivingEntity, State> STATES = new WeakHashMap<>();

    private NuclearDamageCombat() {
    }

    /**
     * Applies one paid primary melee hit of the Nuclear Damage Unit.
     *
     * <p>Called by the shared advanced combat dispatcher after the main hand, fully charged, direct primary hit has fully
     * resolved (and after the legacy units settled). This class registers no attack or damage listener of its own, so a
     * sweep, a secondary hit, an offhand hit and a recursive side effect can never reach this entry point twice.
     *
     * <p>The energy is paid in full through {@link AdvancedEnergy#tryPay(ItemStack, long)}, which keeps the attack
     * amplification reservation of the same attack intact. A failed payment leaves no state change and costs nothing.
     *
     * @param attacker attacking player
     * @param target   living target of the direct hit
     * @param weapon   main hand weapon used for the hit
     */
    public static void onMeleeHit(Player attacker, LivingEntity target, ItemStack weapon) {
        if (attacker.level().isClientSide() || !(attacker.level() instanceof ServerLevel level)) {
            return;
        }
        if (target.level().isClientSide() || !attacker.isAlive() || attacker.isDeadOrDying() || !target.isAlive()
              || target.isDeadOrDying() || target.isRemoved()) {
            return;
        }
        if (!(weapon.getItem() instanceof AtomicEdgeItem edge)) {
            return;
        }
        //Enabled module only: a disabled unit is behaviourally identical to a stack without it
        IModule<NuclearDamageUnit> module = edge.getEnabledModule(weapon, ArmoryModules.NUCLEAR_DAMAGE_UNIT);
        if (module == null) {
            return;
        }
        NuclearDamageUnit custom = module.getCustomInstance();
        if (custom == null) {
            return;
        }
        int count = Math.max(1, Math.min(NuclearDamageUnit.MAX_STACK_SIZE, module.getInstalledCount()));
        double healSuppression = custom.getConfiguredHealSuppression(count);
        double drainFraction = custom.getConfiguredMaxHealthDrain(count);
        double capFraction = custom.getConfiguredMaxHealthCap(count);
        double radiationDose = custom.getConfiguredRadiationDose(count);
        long cost = custom.getConfiguredEnergyCost(count);
        //A drain needs both an amount and a cap; a cap alone is not an effect and its ratio is not part of the price either.
        boolean drainActive = drainFraction > 0.0D && capFraction > 0.0D;
        boolean windowActive = healSuppression > 0.0D || drainActive;
        //Every sub-effect is independent: a zero heal, drain, cap or dose must not block the remaining effective ones.
        //Only an entirely inert configuration (or the 0% tier, which prices everything at zero) does nothing at all.
        if ((!windowActive && radiationDose <= 0.0D) || cost <= 0L) {
            return;
        }
        AttributeInstance maxHealth = target.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth == null) {
            //A living entity always has this attribute, but without it neither the drain nor the suppression window can be
            //maintained. Do not charge for a unit whose paid window cannot be represented.
            if (windowActive) {
                return;
            }
        }
        long now = level.getGameTime();
        //A window that already ran out is dropped first, so a stale modifier can never lower the baseline read below
        State state = windowActive ? activeState(target, now) : null;
        //Shared baseline of this combat round, read before this unit rescales the attribute. It never uses the already
        //reduced getMaxHealth() as a base, and it must be taken before the modifiers below are touched.
        double baseline = windowActive ? CombatTargetState.initialMaxHealth(target) : 0.0D;
        if (windowActive && !(baseline > 0.0D)) {
            return;
        }
        //The payment itself must never eat the attack amplification reservation of the same hit (nor an earlier unit's
        //reservation), so the budget of the weapon is checked explicitly before the single all-or-nothing payment.
        if (AdvancedEnergy.available(weapon) < cost) {
            //No budget: no state, no refresh, no cost, and the amplification still extracts its own share
            return;
        }
        if (!AdvancedEnergy.tryPay(weapon, cost)) {
            //No energy, not enough energy or a refused reservation: no state, no refresh and no cost
            return;
        }
        if (windowActive) {
            if (state == null) {
                state = new State(baseline);
                STATES.put(target, state);
            } else {
                //A later reading can only be lower when an earlier window's modifier is still applied, so the largest
                //observed baseline is the initial maximum health of this window
                state.baseline = Math.max(state.baseline, baseline);
            }
            //Only the strongest paid suppression and the highest paid cap of the window apply, and a lower tier hit must
            //not weaken them. A heal-only or drain-only hit simply leaves the other already paid component untouched.
            if (healSuppression > 0.0D) {
                state.healSuppression = Math.max(state.healSuppression, healSuppression);
            }
            if (drainActive) {
                state.capFraction = Math.max(state.capFraction, capFraction);
                //Each hit adds its own drain on top of the window total, never above the window cap on the shared baseline
                double capAmount = state.capFraction * state.baseline;
                double requested = Math.min(state.appliedReduction + drainFraction * state.baseline, capAmount);
                //Omega defense hook: this drain is an identified attack-context maximum-health mutation, so the Phase Isolation
                //guard of the target gets the chance to recognise and prevent it. The context is opened and closed locally, so a
                //throwing mutation never leaves a stale attack context behind.
                dev.likeazusa2.mekanismarmory.common.omega.defense.PhaseMaxHealthGuard.enterAttackContext(target);
                try {
                    state.appliedReduction = applyReduction(target, maxHealth, requested);
                } finally {
                    dev.likeazusa2.mekanismarmory.common.omega.defense.PhaseMaxHealthGuard.exitAttackContext();
                }
            }
            //A refreshed window is exactly 200 ticks from this hit, never an accumulation of durations
            state.expirationTick = now + NuclearDamageUnit.DURATION_TICKS;
        }
        if (radiationDose > 0.0D) {
            //Exactly one native entity dose per paid primary hit, after the complete payment and every other effect. The
            //native manager owns the global enable check, the capability presence, the playing mode of a player target and
            //the armor resistance, and its entity dosage decays and saves on its own lifetime. That lifetime is deliberately
            //independent of this 200 tick window: neither expiry, death nor leaving the level may clear the native radiation,
            //and no environmental source or attachment is written here.
            IRadiationManager.INSTANCE.radiate(target, radiationDose);
        }
    }

    /**
     * Scales every positive heal of an infected target, whatever native source produced it.
     *
     * <p>The event amount is scaled in place instead of cancelling the event, so other heal handling still runs and only the
     * native {@code heal} funnel is affected. A direct {@code setHealth} call is not a heal and is deliberately not
     * intercepted.
     */
    @SubscribeEvent
    public static void onLivingHeal(LivingHealEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide()) {
            return;
        }
        State state = activeState(entity, entity.level().getGameTime());
        if (state == null) {
            return;
        }
        double amount = event.getAmount();
        if (amount <= 0.0D) {
            return;
        }
        event.setAmount((float) (amount * (1.0D - state.healSuppression)));
    }

    /**
     * Expires this unit's window on the target's own tick, which keeps the cleanup cost proportional to infected entities
     * instead of scanning every loaded entity.
     */
    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity living) || living.level().isClientSide() || STATES.isEmpty()) {
            return;
        }
        State state = STATES.get(living);
        if (state == null) {
            return;
        }
        if (living.isRemoved() || state.isExpired(living.level().getGameTime())) {
            release(living);
        }
    }

    /**
     * Drops the window when the target really dies.
     *
     * <p>Death is cancellable and this class is not the only death handler, so the event comes in at
     * {@link EventPriority#LOWEST} with cancelled events enabled: by then a cancellation from an earlier priority (the
     * default {@code NORMAL} handlers, a listener at {@code LOW} or {@code HIGH}, ...) has already been observed and the
     * already paid infection stays alive. A {@code LOWEST} observer is not ordered against handlers of its own priority
     * that are registered later, and this class does not promise that: only cancellations that were applied before this
     * handler runs are respected. Only an event that is not cancelled releases the window. Vanilla {@code die} returns
     * early on a cancelled event without restoring health, so nothing is healed back here.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onLivingDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide() || event.isCanceled()) {
            return;
        }
        if (STATES.containsKey(entity)) {
            release(entity);
        }
    }

    /**
     * Drops the window as soon as the target leaves the level, so a dimension change or an unload cannot leave an attribute
     * modifier behind on an entity this unit no longer tracks.
     */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof LivingEntity living && STATES.containsKey(living)) {
            release(living);
        }
    }

    /**
     * Drops every window when the server stops. The modifiers are transient, so nothing survives into the next session.
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        if (STATES.isEmpty()) {
            return;
        }
        for (Iterator<Map.Entry<LivingEntity, State>> iterator = STATES.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<LivingEntity, State> entry = iterator.next();
            iterator.remove();
            removeModifier(entry.getKey());
        }
    }

    /**
     * {@return the still running window of this target, or {@code null} if there is none or it has just expired}.
     *
     * <p>An expired window is released here as well, so a hit that arrives before the entity's own tick cannot extend a
     * window that has already run out.
     */
    private static State activeState(LivingEntity target, long now) {
        if (STATES.isEmpty()) {
            return null;
        }
        State state = STATES.get(target);
        if (state == null) {
            return null;
        }
        if (state.isExpired(now)) {
            release(target);
            return null;
        }
        return state;
    }

    /**
     * Replaces this unit's modifier so that the real {@code getMaxHealth()} of the target is lowered by exactly the given
     * amount, then clamps the current health down to the new maximum.
     *
     * <p>The native calculation of an attribute value is
     * <ol>
     * <li>{@code base + sum(ADD_VALUE)},</li>
     * <li>plus {@code ADD_MULTIPLIED_BASE} of that first sum,</li>
     * <li>multiplied by every {@code (1 + ADD_MULTIPLIED_TOTAL)},</li>
     * <li>sanitized by the attribute.</li>
     * </ol>
     * A flat {@code ADD_VALUE} amount is therefore only a flat reduction of the final value while no
     * {@code ADD_MULTIPLIED_BASE} / {@code ADD_MULTIPLIED_TOTAL} modifier exists on the target. With such modifiers the flat
     * amount is scaled as well, which is why the amount is calibrated here instead of being used directly:
     * <ul>
     * <li>{@code F} is the factor of one {@code ADD_VALUE} unit at the final value: {@code (1 + sum(ADD_MULTIPLIED_BASE)) *
     * product(1 + ADD_MULTIPLIED_TOTAL)},</li>
     * <li>{@code V} is the unsanitized value the attribute would have without this unit's modifier,</li>
     * <li>{@code W} is the sanitized value without this unit's modifier, i.e. what {@code getMaxHealth()} reads while the
     * unit is inactive,</li>
     * <li>the desired final value is {@code max(1, W - requested)} and the amount becomes
     * {@code (desired - V) / F}.</li>
     * </ul>
     * Because {@code V} is the unsanitized value, a target close to the native maximum health of the attribute (or to its
     * minimum) is still reduced by the requested amount as long as the desired value itself is a sanitized value.
     *
     * <p>The base attribute value and every foreign modifier are left untouched, the maximum health never drops below one,
     * and the clamp only ever lowers health: the unit never heals and never deals extra damage through {@code setHealth}.
     *
     * @param target    infected target
     * @param maxHealth its maximum health attribute instance
     * @param requested cumulative reduction, already limited to the window cap
     *
     * @return the reduction the final maximum health really received, never negative
     */
    private static double applyReduction(LivingEntity target, AttributeInstance maxHealth, double requested) {
        if (maxHealth.hasModifier(MAX_HEALTH_MODIFIER)) {
            //Dropped first, so the calculation below sees only foreign modifiers and the unit can calibrate from scratch
            maxHealth.removeModifier(MAX_HEALTH_MODIFIER);
        }
        double unmodified = maxHealth.getValue();
        double reduction = 0.0D;
        if (requested > 0.0D) {
            Attribute attribute = maxHealth.getAttribute().value();
            double desired = Math.max(1.0D, attribute.sanitizeValue(unmodified - requested));
            double unsanitized = unsanitizedValue(maxHealth, attribute);
            double factor = addValueFactor(maxHealth);
            if (factor > 0.0D) {
                double amount = (desired - unsanitized) / factor;
                if (amount < 0.0D) {
                    //Only ever a shrink: a sanitized upper bound can never require more maximum health than today
                    maxHealth.addTransientModifier(new AttributeModifier(MAX_HEALTH_MODIFIER, amount,
                          AttributeModifier.Operation.ADD_VALUE));
                }
            }
            //A non-positive factor means no flat modifier can lower this value (the ADD_VALUE phase is zero): the native
            //maximum stays, nothing is divided by zero and the heal suppression of the window is unaffected
            double finalMaximum = maxHealth.getValue();
            reduction = Math.max(0.0D, unmodified - finalMaximum);
            if (target.getHealth() > finalMaximum) {
                //Downward clamp only: the shrink may not leave health above the maximum, and it never heals
                target.setHealth((float) finalMaximum);
            }
        }
        return reduction;
    }

    /**
     * {@return the unsanitized value the given attribute instance would have without this unit's modifier}.
     *
     * <p>This mirrors the native {@code base + sum(ADD_VALUE)}, {@code ADD_MULTIPLIED_BASE}, {@code ADD_MULTIPLIED_TOTAL}
     * order of {@code AttributeInstance#calculateValue} but omits the final {@code sanitizeValue}.
     */
    private static double unsanitizedValue(AttributeInstance instance, Attribute attribute) {
        double value = instance.getBaseValue();
        for (AttributeModifier modifier : instance.getModifiers()) {
            if (modifier.operation() == AttributeModifier.Operation.ADD_VALUE) {
                value += modifier.amount();
            }
        }
        double base = value;
        for (AttributeModifier modifier : instance.getModifiers()) {
            if (modifier.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_BASE) {
                value += base * modifier.amount();
            }
        }
        for (AttributeModifier modifier : instance.getModifiers()) {
            if (modifier.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) {
                value *= 1.0D + modifier.amount();
            }
        }
        return value;
    }

    /**
     * {@return how strongly one {@code ADD_VALUE} unit of this unit's modifier moves the final attribute value}.
     *
     * <p>This is {@code (1 + sum(ADD_MULTIPLIED_BASE)) * product(1 + ADD_MULTIPLIED_TOTAL)}. It is zero or negative only if
     * foreign modifiers completely cancel the flat phase, in which case a {@code ADD_VALUE} modifier cannot lower the value at
     * all.
     */
    private static double addValueFactor(AttributeInstance instance) {
        double factor = 1.0D;
        for (AttributeModifier modifier : instance.getModifiers()) {
            if (modifier.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_BASE) {
                factor += modifier.amount();
            }
        }
        for (AttributeModifier modifier : instance.getModifiers()) {
            if (modifier.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) {
                factor *= 1.0D + modifier.amount();
            }
        }
        return factor;
    }

    private static void release(LivingEntity target) {
        STATES.remove(target);
        removeModifier(target);
    }

    private static void removeModifier(LivingEntity target) {
        AttributeInstance maxHealth = target.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.removeModifier(MAX_HEALTH_MODIFIER);
        }
    }

    /**
     * One infection window of one target entity. Everything here is memory only: it is not serialized and it is dropped with
     * the entity.
     */
    private static final class State {

        /**
         * Shared initial maximum health of this window. Accumulated amounts are always computed from this value, never from
         * the already reduced maximum health.
         */
        private double baseline;

        /**
         * Strongest heal suppression paid in this window.
         */
        private double healSuppression;

        /**
         * Highest drain cap fraction paid in this window.
         */
        private double capFraction;

        /**
         * Cumulative reduction the final maximum health really carries right now. This is the observed difference between
         * the maximum health without this unit's modifier and the maximum health with it, never the raw amount of the
         * modifier, so other maximum health multipliers cannot inflate the accumulated drain.
         */
        private double appliedReduction;

        /**
         * Game time at which this window stops being active.
         */
        private long expirationTick;

        private State(double baseline) {
            this.baseline = baseline;
        }

        private boolean isExpired(long now) {
            return now >= expirationTick;
        }
    }
}
