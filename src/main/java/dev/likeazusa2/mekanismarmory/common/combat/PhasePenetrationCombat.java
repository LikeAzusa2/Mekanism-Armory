package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.PhasePenetrationUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import mekanism.api.gear.IModule;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

/**
 * Combat integration for the Phase Penetration Unit.
 *
 * <p>The unit re-partitions the one native damage sequence of the primary Atomic Edge hit instead of adding a second hit: it
 * converts a fraction of the normal primary melee damage into a part that does not meet the armor reduction, the resistance
 * reduction or the protection enchantment. The rest of the damage keeps its normal reductions, and the armor-piercing bonus
 * of the legacy Atomic Disintegration Unit keeps being reduced by resistance and protection exactly as before.
 *
 * <p>The reduction modifiers of this unit are registered in the incoming damage event after the legacy handlers, so they run
 * after the legacy modifier inside the same reduction stage and can correct a nonlinear armor reduction by a difference
 * instead of overwriting another modifier. The affordability is decided when the armor reduction of that same container really
 * executes, because only then the shield block fraction and the costs already claimed by the legacy units are known. If the
 * weapon cannot pay all of them the whole effect is skipped and the hit keeps its normal damage.
 *
 * <p>Two details of the fixed vanilla code matter and are both handled explicitly:
 * <ul>
 * <li>{@code LivingEntity#getDamageAfterMagicAbsorb} reduces a local damage value for resistance and writes the reduction as a
 * difference, but writes the protection reduction as {@code containerValue - localValue}. Exempting the converted part from
 * resistance therefore increases the container value, which the protection stage would immediately take back. The protection
 * modifier compensates exactly that difference per container, using the native {@link EnchantmentHelper#getDamageProtection}
 * and {@link CombatRules#getDamageAfterMagicAbsorb} values of the same source.</li>
 * <li>Armor, resistance and protection are nonlinear in sequence, so no reduction is scaled with the total damage. The armor
 * modifier applies the difference between the reduction of the full normal portion and the reduction of the unconverted
 * normal portion.</li>
 * </ul>
 *
 * <p>The unit is charged exactly once per successful primary hit, at the shared post-damage stage, and only when that hit
 * really applied health damage or consumed absorption. A full block charges nothing, a partial block charges the full cost,
 * and a cancelled hit charges nothing.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class PhasePenetrationCombat {

    private PhasePenetrationCombat() {
    }

    /**
     * Registers the reduction modifiers of this unit for the recorded primary attack.
     *
     * <p>Low priority so this handler runs after the legacy incoming-damage handlers: the legacy armor modifier is inserted
     * first and therefore executes first inside the armor stage, which is what allows this unit to add its difference instead
     * of replacing it. Nothing is registered for a unit that is missing, disabled, at 0% or priced at zero.
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (event.isCanceled() || AdvancedCombatEvents.isSecondary()) {
            return;
        }
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        DamageSource source = event.getSource();
        AdvancedCombatEvents.AttackSnapshot snapshot = AdvancedCombatEvents.match(source, target);
        if (snapshot == null) {
            return;
        }
        ItemStack stack = snapshot.weapon();
        if (!(stack.getItem() instanceof AtomicEdgeItem edge)) {
            return;
        }
        IModule<PhasePenetrationUnit> unit = edge.getEnabledModule(stack, ArmoryModules.PHASE_PENETRATION_UNIT);
        if (unit == null) {
            return;
        }
        int count = Math.max(1, Math.min(PhasePenetrationUnit.MAX_STACK_SIZE, unit.getInstalledCount()));
        PhasePenetrationUnit custom = unit.getCustomInstance();
        if (custom == null) {
            return;
        }
        double fraction = custom.getConfiguredPenetrationFraction(count);
        long cost = custom.getConfiguredEnergyCost(count);
        float originalDamage = snapshot.originalDamage();
        if (fraction <= 0.0D || cost <= 0L || originalDamage <= 0.0F) {
            return;
        }
        Plan plan = snapshot.phasePlan();
        plan.reset((float) fraction, originalDamage, cost, stack);
        DamageContainer container = event.getContainer();
        if (!source.is(DamageTypeTags.BYPASSES_ARMOR)) {
            container.addModifier(DamageContainer.Reduction.ARMOR,
                  (damageContainer, reduction) -> onArmorReduction(plan, damageContainer, reduction, target, source));
        }
        container.addModifier(DamageContainer.Reduction.MOB_EFFECTS, (damageContainer, reduction) -> onResistanceReduction(plan, damageContainer, reduction));
        container.addModifier(DamageContainer.Reduction.ENCHANTMENTS,
              (damageContainer, reduction) -> onProtectionReduction(plan, damageContainer, reduction, target, source));
    }

    /**
     * Settles the fee of this unit for a valid primary hit after the legacy units settled theirs.
     *
     * @param snapshot attacked snapshot of the running attack
     * @param player   attacking player
     * @param target   primary target
     */
    static void settle(AdvancedCombatEvents.AttackSnapshot snapshot, Player player, LivingEntity target) {
        Plan plan = snapshot.phasePlan();
        if (!plan.applied || plan.paid || plan.penetrated <= 0.0F || plan.cost <= 0L) {
            return;
        }
        if (snapshot.target() != target || !player.isAlive() || player.getMainHandItem() != plan.weapon) {
            return;
        }
        plan.paid = true;
        AdvancedEnergy.tryPay(plan.weapon, plan.cost);
    }

    /**
     * Corrects the armor reduction so only the unconverted normal portion is reduced by armor.
     *
     * <p>The container value at this stage is the damage that survived the shield, made of the unconverted normal portion, the
     * converted portion and the surviving legacy bonus. The legacy modifier already replaced the reduction of the combined
     * damage with the reduction of the normal portion alone; this modifier moves that reduction to the unconverted normal
     * portion by adding the signed difference of the two nonlinear reductions, so armor is bypassed by the converted part while
     * the legacy bonus keeps its own armor bypass.
     */
    private static float onArmorReduction(Plan plan, DamageContainer container, float reduction, LivingEntity target, DamageSource source) {
        float processedDamage = container.getNewDamage();
        if (!plan.decided) {
            //The armor stage is the first stage of the native pipeline that knows the final shield block fraction, so this is
            //where the budget of the attack is known and where the effect is either taken or skipped as a whole
            decide(plan, target, source);
        }
        if (!plan.applied || processedDamage <= 0.0F) {
            return reduction;
        }
        float combined = processedDamage + container.getBlockedDamage();
        float survivingFraction = combined <= 0.0F ? 0.0F : Math.max(0.0F, Math.min(1.0F, processedDamage / combined));
        //The extra damage of the legacy unit that survived the shield, so the normal portion can be isolated exactly
        float normalPortion = Math.max(0.0F, plan.originalDamage * survivingFraction);
        float penetrated = Math.min(normalPortion, plan.fraction * normalPortion);
        plan.penetrated = penetrated;
        if (penetrated <= 0.0F) {
            return reduction;
        }
        float armor = target.getArmorValue();
        float toughness = (float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        float remainingNormal = normalPortion - penetrated;
        float reductionOnNormal = normalPortion - CombatRules.getDamageAfterAbsorb(target, normalPortion, source, armor, toughness);
        float reductionOnRemaining = remainingNormal - CombatRules.getDamageAfterAbsorb(target, remainingNormal, source, armor, toughness);
        float adjusted = reduction + reductionOnRemaining - reductionOnNormal;
        //Only the final reduction is clamped, so other modifiers of the armor stage keep their contribution
        return Math.max(0.0F, Math.min(adjusted, processedDamage));
    }

    /**
     * Exempts the converted part from the resistance reduction.
     *
     * <p>The native resistance reduction is linear in the damage it is applied to, so this modifier subtracts the share of the
     * converted part from the provided reduction and remembers the restored amount for the protection stage.
     */
    private static float onResistanceReduction(Plan plan, DamageContainer container, float reduction) {
        if (!plan.applied || plan.penetrated <= 0.0F) {
            return reduction;
        }
        float current = container.getNewDamage();
        if (current <= 0.0F) {
            plan.restored = 0.0F;
            return reduction;
        }
        float fraction = Math.max(0.0F, Math.min(1.0F, reduction / current));
        float restored = plan.penetrated * fraction;
        plan.restored = restored;
        //Compensates the native difference between the local resistance output and the container value in the next stage
        return Math.max(0.0F, reduction - restored);
    }

    /**
     * Compensates the native protection calculation for the container value this unit raised in the resistance stage.
     *
     * <p>Vanilla computes the protection reduction as {@code containerValue - protectedLocalValue}, where the local value is
     * the resistance output of the untouched local damage value. Raising the container value for the converted part would
     * therefore be taken back here, and the converted part would still be reduced by protection. The wanted reduction is the
     * protection reduction of the unconverted, resistance-reduced portion only, so the difference is added.
     */
    private static float onProtectionReduction(Plan plan, DamageContainer container, float reduction, LivingEntity target, DamageSource source) {
        if (!plan.applied || plan.penetrated <= 0.0F) {
            return reduction;
        }
        float base = Math.max(0.0F, plan.penetrated - plan.restored);
        float protection = 0.0F;
        if (target.level() instanceof ServerLevel serverLevel) {
            //Exactly the native value vanilla used for this damage source and target
            protection = EnchantmentHelper.getDamageProtection(serverLevel, target, source);
        }
        float protectedBase = CombatRules.getDamageAfterMagicAbsorb(base, protection);
        float adjusted = reduction + protectedBase - plan.penetrated;
        return Math.max(0.0F, Math.min(adjusted, container.getNewDamage()));
    }

    /**
     * Decides whether the weapon can pay this unit on top of the attack amplification reservation, the reservation of a
     * higher priority unit and the costs the legacy units already claim for this same hit.
     */
    private static void decide(Plan plan, LivingEntity target, DamageSource source) {
        plan.decided = true;
        if (plan.cost <= 0L || plan.penetratedLimit <= 0.0F) {
            return;
        }
        long available = AdvancedEnergy.available(plan.weapon);
        long owed = 0L;
        PrimaryAttackContext disintegration = PrimaryAttackContext.pendingFor(target, source);
        if (disintegration != null) {
            owed += disintegration.peekPendingCost();
        }
        PrimaryAttackContext breaker = PrimaryAttackContext.breakerPendingFor(target, source);
        if (breaker != null) {
            owed += breaker.getBreakerUnitCost();
        }
        if (owed > 0L) {
            if (available <= owed) {
                return;
            }
            available -= owed;
        }
        if (available < plan.cost) {
            return;
        }
        plan.applied = true;
    }

    /**
     * Mutable decision of one attack, shared by the three reduction modifiers of the same damage container.
     *
     * <p>The armor stage decides whether the effect runs at all; the resistance and protection stages only read the decision
     * and the converted amount, so a skipped effect never touches any reduction.
     */
    static final class Plan {

        private boolean decided;
        private boolean applied;
        private boolean paid;
        private float fraction;
        private float originalDamage;
        private float penetratedLimit;
        private float penetrated;
        private float restored;
        private long cost;
        private ItemStack weapon = ItemStack.EMPTY;

        Plan() {
        }

        private void reset(float fraction, float originalDamage, long cost, ItemStack weapon) {
            this.decided = false;
            this.applied = false;
            this.paid = false;
            this.fraction = fraction;
            this.originalDamage = originalDamage;
            this.penetratedLimit = originalDamage * fraction;
            this.penetrated = 0.0F;
            this.restored = 0.0F;
            this.cost = cost;
            this.weapon = weapon;
        }
    }
}
