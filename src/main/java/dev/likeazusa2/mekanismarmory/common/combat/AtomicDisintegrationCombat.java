package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.AtomicDisintegrationUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.api.gear.IModule;
import mekanism.common.content.gear.mekatool.ModuleAttackAmplificationUnit;
import mekanism.common.registries.MekanismModules;
import mekanism.common.util.StorageUtils;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;

/**
 * Combat integration for the Atomic Disintegration Unit.
 *
 * <p>The bonus is a fixed, armor-bypassing addition to the primary melee hit of the Atomic Edge. It is applied on the one
 * native NeoForge damage pipeline: the incoming damage event adds the bonus to the damage container and replaces the armor
 * reduction vanilla would have derived from the combined total with the reduction vanilla would have derived from the
 * original damage alone. The original damage therefore keeps its normal armor/toughness reduction while the bonus bypasses
 * it. Resistance, enchantment protection, absorption, shields, invulnerability frames and death/totem handling are all left
 * to vanilla.
 *
 * <p>The unit shares the transient {@link PrimaryAttackContext} with the Shield Breaker Unit: each unit records and settles
 * its own claim, so the two may be installed together in either configuration and neither cleanup can drop, replay or
 * re-charge the other's claim.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class AtomicDisintegrationCombat {

    private AtomicDisintegrationCombat() {
    }

    /**
     * Remembers the primary entity of the current attack. Lowest priority with cancelled events enabled so that another
     * handler cancelling the attack is observed and any stale context is dropped. Clients are ignored before the context is
     * touched. Multi-part targets (for example the Ender Dragon) are resolved to their parent entity because vanilla
     * forwards the hit and the resulting damage event to that parent.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onAttackEntity(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (player.level().isClientSide()) {
            return;
        }
        if (event.isCanceled()) {
            PrimaryAttackContext.clear();
            return;
        }
        Entity attackTarget = event.getTarget();
        if (attackTarget instanceof PartEntity<?> part) {
            attackTarget = part.getParent();
        }
        if (!(attackTarget instanceof LivingEntity target)) {
            PrimaryAttackContext.clear();
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (stack.getItem() instanceof AtomicEdgeItem) {
            PrimaryAttackContext.record(player, target, stack);
        } else {
            PrimaryAttackContext.clear();
        }
    }

    /**
     * Adds the disintegration bonus before shield/armor processing and corrects the armor reduction for the bonus.
     *
     * <p>The ambient attack amplification reservation of the attack is also recorded here as early as possible, so both unit
     * handlers of this attack see the same reservation floor and neither can spend energy that the attack amplification unit
     * still needs for its own late extraction. That floor is the native amplification cost only; the reservation of a higher
     * priority Armory unit is read separately in {@link #tryApplyBonus} and never merged into it, so a temporal cost that its
     * own post-damage stage already paid can never be reserved twice.
     */
    @SubscribeEvent
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (event.isCanceled()) {
            return;
        }
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        DamageSource source = event.getSource();
        if (!source.is(DamageTypes.PLAYER_ATTACK)) {
            return;
        }
        if (!(source.getEntity() instanceof Player player) || source.getDirectEntity() != player) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AtomicEdgeItem edge)) {
            PrimaryAttackContext.clear();
            return;
        }
        PrimaryAttackContext context = PrimaryAttackContext.match(player, target, stack);
        if (context == null) {
            return;
        }
        long reservedForAttackAmplification = reservedForAttackAmplification(stack);
        context.reserveForAmplification(reservedForAttackAmplification);
        //The bonus is paid once per primary attack: ignore a duplicate sequence for an attack that already procced
        if (context.isPending()) {
            return;
        }
        if (!tryApplyBonus(event, player, target, edge, stack, source, context, reservedForAttackAmplification)) {
            //A primary attempt that did not proc must not leave a usable disintegration claim behind for a later damage
            //event. The Shield Breaker unit runs in the later native shield block event and needs this same context, so the
            //context is only dropped when the breaker cannot use it either.
            if (edge.getEnabledModule(stack, ArmoryModules.PHASE_BREAKER_UNIT) == null) {
                PrimaryAttackContext.clear();
            }
        }
    }

    private static boolean tryApplyBonus(LivingIncomingDamageEvent event, Player player, LivingEntity target, AtomicEdgeItem edge,
          ItemStack stack, DamageSource source, PrimaryAttackContext context, long reservedForAttackAmplification) {
        //Vanilla rejected hits must stay rejected: do not turn an invulnerability-frame hit into an accepted hit
        if (target.invulnerableTime > 10 || target.isDeadOrDying() || !target.isAlive() || player.isDeadOrDying()) {
            return false;
        }
        if (player.getAttackStrengthScale(0.5F) < 1.0F) {
            return false;
        }
        IModule<AtomicDisintegrationUnit> unit = edge.getEnabledModule(stack, ArmoryModules.ATOMIC_DISINTEGRATION_UNIT);
        if (unit == null) {
            return false;
        }
        int count = Math.max(1, Math.min(AtomicDisintegrationUnit.MAX_STACK_SIZE, unit.getInstalledCount()));
        //Native Mekanism rebuilds the custom instance when replaceModuleConfig changes a config list, and the instance binds
        //the configured multiplier immutably. Reading it from this attack's installed module therefore applies a tweaker
        //change to the next hit without a static cache, while stacks with different configs stay independent.
        AtomicDisintegrationUnit custom = unit.getCustomInstance();
        if (custom == null) {
            return false;
        }
        int bonus = custom.getConfiguredBonusDamage(count);
        long unitCost = custom.getConfiguredEnergyCost(count);
        if (bonus <= 0 || unitCost <= 0) {
            return false;
        }
        IEnergyContainer energy = StorageUtils.getEnergyContainer(stack, 0);
        if (energy == null) {
            return false;
        }
        //The documented energy order of one hit is attack amplification, the higher priority unit reservation (the Temporal
        //Overdrive Unit reserves its own cost before this legacy unit decides), then the legacy units. The pre-legacy
        //reservation is read live from AdvancedEnergy and kept separate from the amplification reservation: it is a cost that
        //is still unpaid at this stage, never part of the native attack amplification floor that this class owns.
        long reservedForTemporal = AdvancedEnergy.preLegacyReserve(stack);
        long reservedTotal = reservedForAttackAmplification + reservedForTemporal;
        long stored = energy.getEnergy();
        if (stored < reservedForAttackAmplification || stored < reservedTotal || stored - reservedTotal < unitCost) {
            //The attack amplification unit's own cost is extracted later in AtomicEdgeItem#hurtEnemy, after the hit and sweeps,
            //and the pre-legacy reservation belongs to the higher priority unit of the same hit, so both have to be kept
            //available here instead of being stolen by the disintegration unit
            return false;
        }
        DamageContainer container = event.getContainer();
        float baseDamage = container.getNewDamage();
        if (baseDamage <= 0.0F) {
            return false;
        }
        float combinedDamage = baseDamage + bonus;
        container.setNewDamage(combinedDamage);

        //Armor is nonlinear, so the reduction itself is replaced rather than scaled: at the armor stage the container holds
        //the damage actually being processed (after a partial shield block or invulnerability reduction). A shield block
        //removes base and bonus proportionally, so the surviving bonus is derived from the blocked fraction and subtracted
        //there to obtain the equivalent base portion. The signed difference is always applied because the reduction for the
        //combined total can be lower than the reduction for the base damage. Armor and toughness are read at armor time so
        //armor broken by this hit is mitigated like native armor would be.
        if (!source.is(DamageTypeTags.BYPASSES_ARMOR)) {
            container.addModifier(DamageContainer.Reduction.ARMOR, (damageContainer, reduction) -> {
                float processedDamage = damageContainer.getNewDamage();
                float survivingFraction = Math.max(0.0F, Math.min(1.0F,
                      (combinedDamage - damageContainer.getBlockedDamage()) / combinedDamage));
                float remainingBonus = bonus * survivingFraction;
                float basePortion = Math.max(0.0F, processedDamage - remainingBonus);
                float armor = target.getArmorValue();
                float toughness = (float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
                float reductionOnCombined = processedDamage - CombatRules.getDamageAfterAbsorb(target, processedDamage, source, armor, toughness);
                float reductionOnBase = basePortion - CombatRules.getDamageAfterAbsorb(target, basePortion, source, armor, toughness);
                float adjusted = reduction + reductionOnBase - reductionOnCombined;
                //Only the final reduction is clamped, so other armor modifiers keep their contribution
                return Math.max(0.0F, Math.min(adjusted, processedDamage));
            });
        }
        context.markPending(source, unitCost);
        return true;
    }

    /**
     * Charges the energy only for a damage sequence that actually applied damage or consumed absorption.
     *
     * <p>This settles only the disintegration claim of the attack. A pending Shield Breaker claim of the same attack survives
     * this handler and is finished by its own post-damage handler in either registration order.
     */
    @SubscribeEvent
    public static void onDamagePost(LivingDamageEvent.Post event) {
        PrimaryAttackContext context = PrimaryAttackContext.pendingFor(event.getEntity(), event.getSource());
        if (context == null) {
            return;
        }
        Player player = context.getPlayer();
        ItemStack weapon = context.getWeapon();
        long cost = context.consume();
        if (cost <= 0L) {
            return;
        }
        float applied = event.getNewDamage() + event.getReduction(DamageContainer.Reduction.ABSORPTION);
        if (applied <= 0.0F) {
            //Cancelled or fully blocked by a shield: no damage and no absorption happened, so nothing is charged
            return;
        }
        if (player == null || !player.isAlive() || player.getMainHandItem() != weapon || !(weapon.getItem() instanceof AtomicEdgeItem)) {
            return;
        }
        IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
        if (energy == null) {
            return;
        }
        energy.extract(cost, Action.EXECUTE, AutomationType.MANUAL);
    }

    private static long attackAmplificationCost(AtomicEdgeItem edge, ItemStack stack) {
        IModule<ModuleAttackAmplificationUnit> amplification = edge.getEnabledModule(stack, MekanismModules.ATTACK_AMPLIFICATION_UNIT);
        if (amplification == null) {
            return 0L;
        }
        int damage = amplification.getCustomInstance().getDamage();
        return damage <= 0 ? 0L : AtomicEdgeItem.attackEnergyCost(damage);
    }

    /**
     * {@return the energy that must stay reserved for the attack amplification unit's own cost on this weapon}.
     *
     * <p>The attack amplification unit extracts its cost later in {@code AtomicEdgeItem#hurtEnemy}, after the hit and sweeps,
     * so any other unit that spends energy during the same attack has to keep this amount available. This is the single
     * source of truth for that reservation, shared by the disintegration and Shield Breaker units so neither can steal it.
     */
    static long reservedForAttackAmplification(ItemStack stack) {
        if (stack.getItem() instanceof AtomicEdgeItem edge) {
            return attackAmplificationCost(edge, stack);
        }
        return 0L;
    }
}
