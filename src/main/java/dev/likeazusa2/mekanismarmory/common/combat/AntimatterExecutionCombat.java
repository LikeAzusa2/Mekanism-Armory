package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.AntimatterExecutionUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import mekanism.api.energy.IEnergyContainer;
import mekanism.api.gear.IModule;
import mekanism.common.util.StorageUtils;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Combat integration for the Antimatter Execution Unit.
 *
 * <p>The execution is not part of the ordinary weapon damage: after the primary melee hit has fully settled (including the
 * Nuclear Damage and Chain Fission effects of the same hit), the unified melee dispatcher calls
 * {@link #onMeleeHit(Player, LivingEntity, ItemStack)} once. If the target's post-hit health is strictly below the
 * configured fraction of the shared combat baseline, the unit performs one independent native {@code hurt} with its own
 * damage type. That strike keeps shields, armor, resistance, protection, absorption, invulnerability, cancellation, totem
 * saving, kill credit and loot handling in the vanilla pipeline; the unit never calls {@code setHealth} or {@code kill}.
 *
 * <p>An independent strike that immediately follows a primary hit would normally be rejected by the victim's remaining
 * invulnerability frames. The unit's damage type is therefore expected to be listed only in
 * {@code minecraft:damage_type/bypasses_cooldown} by the centralized data integrator. That minimal exemption lets the native
 * {@code hurt} run without the unit clearing the victim's invulnerability state itself. The unit never touches the frame
 * counter, never retries a rejected hit and never recurses into the other Armory units because the unified dispatcher only
 * invokes post-hit units for the original primary attack.
 *
 * <p><b>Payment order.</b> The cost is prepaid, not postpaid:
 * <ol>
 * <li>{@link AdvancedEnergy#available(ItemStack)} has to cover the full cost, so the native attack amplification reservation
 * (and any earlier reservation of the attack) is never stolen,</li>
 * <li>the weapon's own native energy container is held, and the complete cost is extracted once through
 * {@link AdvancedEnergy#tryPay(ItemStack, long)}; nothing is paid partially,</li>
 * <li>only then is the single native {@link AdvancedCombatEvents#hurtSecondary(LivingEntity, DamageSource, float)} performed,
 * never repeated and never preceded by another "try the hit and hope to pay afterwards" attempt,</li>
 * <li>a short-lived capture bound to the exact damage source instance and target confirms in
 * {@link LivingDamageEvent.Post} that health was really changed or absorption consumed. Death by the strike, and a totem
 * saving the target, are real effects; a cancelled, zeroed, fully blocked or absolutely immune sequence is not,</li>
 * <li>when no real effect happened, the prepaid cost is added back to the <em>current</em> balance of that same native
 * container in a {@code finally} block, after the capture slot was restored. The refund is the exact prepaid amount and
 * never a restored balance snapshot, so energy another handler legitimately consumed during the same strike stays consumed.
 * The Atomic Edge registers a {@code ComponentBackedNoClampEnergyContainer}, whose {@code setEnergy} does not clamp to
 * capacity or to an insertion rate, so the refund is complete even when the container is at its capacity again.</li>
 * </ol>
 *
 * <p>Because the cost leaves the weapon before the native hit, every other handler of that hit already observes the reduced
 * balance and cannot spend the execution budget a second time. The {@code available} check and the payment are two statements
 * of one synchronous method with no damage event between them, so the prepayment either takes the complete cost or nothing at
 * all: the unit never hits first and hopes to be paid afterwards, and no transaction framework is needed.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class AntimatterExecutionCombat {

    private static final Logger LOGGER = LoggerFactory.getLogger("MekanismArmory/AntimatterExecution");

    /**
     * Damage type of the independent execution strike. The data file is owned by this module; only the shared cooldown tag
     * entry is added by the centralized integrator.
     */
    public static final ResourceKey<DamageType> EXECUTION_DAMAGE_TYPE =
          ResourceKey.create(Registries.DAMAGE_TYPE, MekanismArmory.id("antimatter_execution"));

    /**
     * Upper bound of the raw execution damage. The raw amount is far beyond any legitimate target's health, so this cap only
     * keeps a corrupted or absurd maximum-health value from producing a non-finite damage value.
     */
    private static final float MAX_RAW_DAMAGE = 1.0E30F;

    /**
     * Short-lived capture for the damage sequence started by this unit on this thread. It is bound to the exact damage
     * source instance, which makes unrelated damage of the same tick incapable of confirming the execution. The slot is
     * saved and restored in a {@code try/finally} so nested or failing damage sequences cannot leak a capture.
     */
    private static final ThreadLocal<ExecutionCapture> ACTIVE_CAPTURE = new ThreadLocal<>();

    private AntimatterExecutionCombat() {
    }

    /**
     * Called once by the unified melee dispatcher after the primary hit and the other post-hit units have settled.
     *
     * <p>This is the only entry point of the unit. The method performs no listening of its own for attacks, so sweep
     * victims, projectiles, offhand attacks, mob attacks and the unit's own follow-up strike can never trigger it.
     *
     * @param attacker player whose main-hand Atomic Edge caused the primary hit
     * @param target   primary melee target of that hit
     * @param weapon   exact main-hand stack of the attack
     */
    public static void onMeleeHit(Player attacker, LivingEntity target, ItemStack weapon) {
        if (attacker.level().isClientSide() || !(attacker.level() instanceof ServerLevel)) {
            return;
        }
        if (!(weapon.getItem() instanceof AtomicEdgeItem edge)) {
            return;
        }
        if (!target.isAlive() || target.isDeadOrDying() || target.isRemoved() || attacker.isDeadOrDying()) {
            return;
        }
        //Enabled module only: a disabled unit is behaviourally identical to a stack without it
        IModule<AntimatterExecutionUnit> unit = edge.getEnabledModule(weapon, ArmoryModules.ANTIMATTER_EXECUTION_UNIT);
        if (unit == null) {
            return;
        }
        int installedCount = unit.getInstalledCount();
        if (installedCount < 1 || installedCount > AntimatterExecutionUnit.MAX_STACK_SIZE) {
            return;
        }
        //Native Mekanism rebuilds the custom instance when replaceModuleConfig changes a config list, and the instance binds
        //the configured multiplier immutably. Reading it from this attack's installed module applies a tweaker change to the
        //next hit without a static cache, while stacks with different configs stay independent.
        AntimatterExecutionUnit custom = unit.getCustomInstance();
        if (custom == null) {
            return;
        }
        int thresholdUnits = custom.getConfiguredThresholdUnits(installedCount);
        long cost = custom.getConfiguredEnergyCost(installedCount);
        if (thresholdUnits <= 0 || cost <= 0L) {
            //The 0% tier and a zero selected threshold have neither an execution threshold nor a cost and must not trigger.
            return;
        }
        double initialMaxHealth = CombatTargetState.initialMaxHealth(target);
        if (!Double.isFinite(initialMaxHealth) || initialMaxHealth <= 0.0D) {
            return;
        }
        if (!isStrictlyBelowUnits(target.getHealth(), initialMaxHealth, thresholdUnits)) {
            return;
        }
        //Keep the attack amplification unit's own late extraction affordable. This is a read-only check; the actual payment
        //is the single all-or-nothing prepayment below, before any native hit happens.
        if (AdvancedEnergy.available(weapon) < cost) {
            return;
        }
        //The container wrapper of the prepayment is held for the whole strike: it is the storage the cost is taken from and
        //the storage the refund goes back to.
        IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
        if (energy == null) {
            return;
        }
        DamageSource source = executionSource(attacker);
        if (source == null) {
            return;
        }
        if (!AdvancedEnergy.tryPay(weapon, cost)) {
            //tryPay extracts nothing at all when it fails, so there is nothing prepaid to refund and nothing to warn about.
            return;
        }
        PrepaidExecution prepaid = new PrepaidExecution(energy, weapon, cost);
        ExecutionCapture capture = new ExecutionCapture(source, target);
        ExecutionCapture previous = ACTIVE_CAPTURE.get();
        ACTIVE_CAPTURE.set(capture);
        try {
            //The recursive gate inside hurtSecondary keeps the seven new units from reacting to this follow-up strike. The
            //native hurt keeps every defensive and death path, including a successful totem save. It is performed exactly
            //once: no retry, no second attempt after a rejected or zeroed sequence.
            AdvancedCombatEvents.hurtSecondary(target, source, executionDamage(initialMaxHealth, target.getAbsorptionAmount()));
        } finally {
            if (previous == null) {
                ACTIVE_CAPTURE.remove();
            } else {
                ACTIVE_CAPTURE.set(previous);
            }
            //The capture is taken out of the slot first, so no third-party Post event of a re-entrant sequence can be
            //mistaken for the execution that is about to be refunded. Death, a totem save and any positive health or
            //absorption change are real effects and keep the prepaid cost; a cancelled, zeroed, fully blocked, immune or
            //exception-interrupted strike is refunded in full.
            if (!capture.applied) {
                prepaid.refund(target);
            }
        }
        //A real effect keeps exactly the prepaid cost. There is no second payment, no refund and no warning-with-free-effect
        //path: the unit either paid before the strike or it never struck.
    }

    /**
     * Scale of the basis point threshold: a limit of {@code thresholdBasisPoints} percent of the maximum health is
     * {@code initialMaxHealth * thresholdBasisPoints / THRESHOLD_SCALE}.
     */
    public static final int THRESHOLD_SCALE = 10_000;

    /**
     * {@return whether the current health is strictly below {@code initialMaxHealth * basisPoints / 10000}}.
     *
     * <p>Both {@code health} and the recorded baseline originate from a {@code float} maximum health, so multiplying them by
     * the small integer {@value #THRESHOLD_SCALE} is exact in {@code double}. The comparison is therefore a comparison
     * against the exact configured limit, which keeps a health exactly at the limit from executing without any epsilon
     * tolerance.
     *
     * @param health               current health of the target
     * @param initialMaxHealth     shared initial maximum health of the fight
     * @param thresholdBasisPoints exact threshold in basis points, {@code 0..3000}
     */
    public static boolean isStrictlyBelow(float health, double initialMaxHealth, int thresholdBasisPoints) {
        return (double) health * THRESHOLD_SCALE < initialMaxHealth * thresholdBasisPoints;
    }

    /**
     * {@return whether the current health is strictly below the exact configured limit}.
     *
     * <p>This is the gate the unit itself uses. The limit is {@code initialMaxHealth * thresholdUnits / 20000}, where
     * {@code thresholdUnits} is the selected half-percent step multiplied by the common power percentage. Both sides are
     * multiplied by the small integer {@value AntimatterExecutionUnit#THRESHOLD_UNIT_SCALE}, so a selected 2.5% at 25% power
     * (exactly 125 units) is compared without any binary rounding or epsilon tolerance.
     *
     * @param health           current health of the target
     * @param initialMaxHealth shared initial maximum health of the fight
     * @param thresholdUnits   exact threshold in {@code 1/20000} units, {@code 0..6000}
     */
    public static boolean isStrictlyBelowUnits(float health, double initialMaxHealth, int thresholdUnits) {
        return (double) health * AntimatterExecutionUnit.THRESHOLD_UNIT_SCALE < initialMaxHealth * thresholdUnits;
    }

    /**
     * Confirms that the damage sequence started by this unit actually changed health or consumed absorption.
     *
     * <p>The event is matched by the exact damage source instance and target of the capture, so unrelated damage cannot
     * confirm the execution. This listener only observes; it never starts a hit of its own.
     */
    @SubscribeEvent
    public static void onDamagePost(LivingDamageEvent.Post event) {
        ExecutionCapture capture = ACTIVE_CAPTURE.get();
        if (capture == null || capture.source != event.getSource() || capture.target != event.getEntity()) {
            return;
        }
        if (event.getNewDamage() > 0.0F || event.getReduction(DamageContainer.Reduction.ABSORPTION) > 0.0F) {
            capture.applied = true;
        }
    }

    /**
     * {@return a damage source that attributes the strike directly and logically to the attacking player}.
     *
     * @param attacker player whose primary hit triggered the execution
     */
    private static DamageSource executionSource(Player attacker) {
        Holder<DamageType> holder = attacker.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
              .getHolder(EXECUTION_DAMAGE_TYPE).orElse(null);
        if (holder == null) {
            //The module data file is missing or failed to load: do not invent a vanilla damage type, simply do not execute.
            return null;
        }
        return new DamageSource(holder, attacker, attacker);
    }

    /**
     * {@return the finite raw execution damage: ten times the shared initial maximum health plus the target's current
     * absorption}.
     *
     * <p>Including the absorption makes the strike lethal even through a full absorption bar, while the native pipeline
     * still consumes that absorption first. The arithmetic is done in {@code double} and clamped to a finite float so a
     * corrupted maximum-health value cannot produce NaN or infinity.
     */
    private static float executionDamage(double initialMaxHealth, float absorption) {
        double raw = 10.0D * initialMaxHealth + Math.max(0.0D, absorption);
        if (!Double.isFinite(raw) || raw >= MAX_RAW_DAMAGE) {
            return MAX_RAW_DAMAGE;
        }
        return (float) Math.max(0.0D, raw);
    }

    private static final class ExecutionCapture {

        private final DamageSource source;
        private final LivingEntity target;
        private volatile boolean applied;

        private ExecutionCapture(DamageSource source, LivingEntity target) {
            this.source = source;
            this.target = target;
        }
    }

    /**
     * Local, single-use credential of one prepaid execution.
     *
     * <p>It is not a transaction framework: it holds the native container that was bound to the very weapon stack of the
     * prepayment, that stack, and the exact amount this unit prepaid. The refund adds that amount back to the balance the
     * container holds at that moment, so every other consumption of the same strike stays consumed, and the refund is
     * complete even though the container may be at its capacity again.
     */
    private static final class PrepaidExecution {

        private final IEnergyContainer energy;
        private final ItemStack weapon;
        private final long cost;
        private boolean refunded;

        private PrepaidExecution(IEnergyContainer energy, ItemStack weapon, long cost) {
            this.energy = energy;
            this.weapon = weapon;
            this.cost = cost;
        }

        /**
         * Adds the prepaid amount back to the current balance, exactly once, after every removal of the capture slot so no
         * re-entrant Post event of a third party steal can be mistaken for the execution that was just refunded.
         *
         * <p>No container identity is compared: a fresh capability query of the same stack creates a new handler wrapper
         * around the same attached energy data, so a different wrapper object does not mean a different storage. The wrapper
         * held here is the one the prepayment was taken from, and it reads and writes whatever that storage contains now, so
         * the refund is the exact prepaid amount on top of every other legitimate consumption of the strike - never a
         * restored balance snapshot.
         *
         * @param target target of the execution, used for diagnostics only
         */
        private void refund(LivingEntity target) {
            if (refunded) {
                return;
            }
            refunded = true;
            long current = energy.getEnergy();
            //The Atomic Edge uses ComponentBackedNoClampEnergyContainer, whose setEnergy stores the value unchanged, so the
            //refund is not limited by the insert rate or the current capacity.
            energy.setEnergy(current + cost);
            LOGGER.debug("Refunded the prepaid {} J of an ineffective antimatter execution against {} (weapon {}), now {}",
                  cost, target, weapon.getItem(), current + cost);
        }
    }
}
