package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.PhaseBreakerUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.api.gear.IModule;
import mekanism.common.util.StorageUtils;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Combat integration for the Shield Breaker Unit.
 *
 * <p>The unit reacts to the native {@link LivingShieldBlockEvent}: when a fully charged primary melee hit of the Atomic Edge
 * lands on a target that is actually blocking with a shield (a positive native shield block), the unit adds extra shield
 * durability damage, interrupts the target's block for a number of ticks and consumes energy. It never touches health,
 * invulnerability frames, blocking or the death/totem pipeline itself; all of that stays vanilla. A full block still fully
 * blocks, and a partial block still blocks its partial amount, exactly as vanilla would.
 *
 * <p>The extra durability is added to the event's shield damage so {@code LivingEntity#hurtCurrentlyUsedShield} runs exactly
 * as without the unit: native stack handling, the vanilla break callback (which empties the hand and stops the use on its
 * own) and the native sounds/stats are all unchanged.
 *
 * <p>NeoForge 21.1.268 has no event priority above {@link EventPriority#LOWEST}, so a listener registered after the unit at
 * the same priority can still cancel the shield event. The native pipeline then ignores that cancellation and wears the
 * shield regardless, so adding the extra durability inside the shield event itself would destroy a shield that a late
 * cancellation should have left intact. The unit therefore only <em>records a candidate</em> in the shield event and the
 * final decision (including the extra durability) is taken once every listener has returned, in
 * {@link #finalizeShieldBlock(LivingShieldBlockEvent)}, which is invoked by a Mixin at the return of
 * {@code CommonHooks#onDamageBlock}. The native wear, break callback and stat/sound handling still run exactly once in
 * {@code LivingEntity#hurt}; only the final event is modified.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class PhaseBreakerCombat {

    private PhaseBreakerCombat() {
    }

    /**
     * Records an eligible Shield Breaker candidate on the shield event of a fully charged primary Atomic Edge hit.
     *
     * <p>This handler runs at {@link EventPriority#LOWEST} with cancelled events enabled so that it observes the event after
     * all earlier block modifiers (HIGH/NORMAL/LOW) and after the unit's earlier-registered peers at the same priority. It
     * deliberately does not add any shield damage yet: a listener registered after it at the same priority may still cancel
     * the event, and only the final state is allowed to add extra wear. Affordability is also not decided here, because a
     * late listener may still change the full/partial block fraction of the event; the finalization step recomputes it from
     * the completed event. The candidate snapshot (event, source, cost, interrupt ticks, shield item, extra shield damage)
     * is retained on the attack context so the finalization step can accept or drop it.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onShieldBlock(LivingShieldBlockEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        DamageSource source = event.getDamageSource();
        if (!source.is(DamageTypes.PLAYER_ATTACK)) {
            return;
        }
        if (!(source.getEntity() instanceof Player player) || source.getDirectEntity() != player) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof AtomicEdgeItem edge)) {
            return;
        }
        //Native rejected hits (invulnerability frames, dead target or attacker) must not gain any unit extra wear or claim,
        //following the existing disintegration policy. Vanilla may still have worn the shield before its iframe early
        //return, so only the unit's own extra wear is withheld here. Nothing is marked, so nothing can be replayed.
        if (target.invulnerableTime > 10 || target.isDeadOrDying() || !target.isAlive() || player.isDeadOrDying()) {
            PrimaryAttackContext rejected = PrimaryAttackContext.match(player, target, stack);
            if (rejected != null && rejected.isSettled()) {
                PrimaryAttackContext.clear();
            }
            return;
        }
        //The block interrupt is a native player shield cooldown, so the target has to be a player actually using a shield.
        if (!(target instanceof Player blockingPlayer)) {
            return;
        }
        if (!blockingPlayer.isBlocking() || !blockingPlayer.getUseItem().canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            return;
        }
        if (player.getAttackStrengthScale(0.5F) < 1.0F) {
            return;
        }
        PrimaryAttackContext context = PrimaryAttackContext.match(player, target, stack);
        if (context == null || context.isBreakerPending()) {
            return;
        }
        IModule<PhaseBreakerUnit> unit = edge.getEnabledModule(stack, ArmoryModules.PHASE_BREAKER_UNIT);
        if (unit == null) {
            return;
        }
        int count = Math.max(1, Math.min(PhaseBreakerUnit.MAX_STACK_SIZE, unit.getInstalledCount()));
        PhaseBreakerUnit custom = unit.getCustomInstance();
        if (custom == null) {
            return;
        }
        int shieldDamage = custom.getConfiguredShieldDamage(count);
        int interruptTicks = custom.getConfiguredBlockInterruptTicks(count);
        long unitCost = custom.getConfiguredEnergyCost(count);
        //The two subeffects are independent: shield damage alone and block interrupt alone both work. Only a configuration
        //that switched both to zero has no effect and no price, and the unit then does nothing at all.
        if ((shieldDamage <= 0 && interruptTicks <= 0) || unitCost <= 0) {
            return;
        }
        //The attack amplification unit's own cost is extracted later in AtomicEdgeItem#hurtEnemy, so it has to stay available.
        //The reservation lives on the attack context, so both units of this attack use the same floor regardless of which
        //handler ran first.
        long reservedForAmplification = Math.max(AtomicDisintegrationCombat.reservedForAttackAmplification(stack),
              context.getAmplificationReservation());
        context.reserveForAmplification(reservedForAmplification);
        Item shieldItem = blockingPlayer.getUseItem().getItem();
        context.markBreakerCandidate(source, event, unitCost, interruptTicks, shieldItem, shieldDamage);
    }

    /**
     * Finalizes the Shield Breaker decision after every listener of the shield event has returned and before the native
     * shield wear runs.
     *
     * <p>Invoked once per {@code CommonHooks#onDamageBlock} return. It only acts on the exact event retained as the
     * candidate of this attack. The claim is dropped without any extra wear, cost, cooldown or stop-use when the completed
     * event is cancelled, no longer has a positive final block, the target no longer qualifies, the weapon/context changed,
     * the unit config changed, or the unit is not exactly affordable against the final block fraction. Otherwise the
     * configured extra shield damage is appended exactly once to the final event and the claim is marked payable for the
     * post-damage stage. The native {@code hurtCurrentlyUsedShield} then applies the combined shield damage once, keeping
     * the native break callback, stat and sound handling.
     *
     * <p>This method is the actual budget point of the unit, so it is also where the unfinished reservation of a higher
     * priority Armory unit is honoured: the live {@link AdvancedEnergy#preLegacyReserve(ItemStack)} of the hit is subtracted
     * after the native amplification floor and before the disintegration claim, which keeps the documented energy order
     * attack amplification, higher priority reservation, legacy disintegration, breaker. The candidate handler never adds
     * extra wear or decides the final payment itself, and the reservation never becomes part of the amplification floor.
     *
     * @param event the event returned by {@code CommonHooks#onDamageBlock}, or {@code null}
     */
    public static void finalizeShieldBlock(@Nullable LivingShieldBlockEvent event) {
        if (event == null) {
            return;
        }
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) {
            return;
        }
        PrimaryAttackContext context = PrimaryAttackContext.candidateFor(event);
        if (context == null || context.isBreakerPayable()) {
            //No candidate for this exact event, or it was already accepted: never append the extra wear twice.
            return;
        }
        //A late cancellation, or a listener that finally made the event non-blocking, must leave the shield untouched by the
        //unit. Native NeoForge may still wear the shield for the cancelled event, but the unit adds nothing of its own.
        if (event.isCanceled() || !event.getBlocked() || event.getBlockedDamage() <= 0.0F) {
            context.releaseBreakerClaim();
            return;
        }
        if (!(target instanceof Player blockingPlayer)) {
            context.releaseBreakerClaim();
            return;
        }
        Player player = context.getPlayer();
        ItemStack stack = context.getWeapon();
        if (player == null || !player.isAlive() || player.getMainHandItem() != stack
              || !(stack.getItem() instanceof AtomicEdgeItem edge)) {
            context.releaseBreakerClaim();
            return;
        }
        if (!blockingPlayer.isBlocking() || !blockingPlayer.getUseItem().canPerformAction(ItemAbilities.SHIELD_BLOCK)) {
            context.releaseBreakerClaim();
            return;
        }
        if (target.invulnerableTime > 10 || target.isDeadOrDying() || !target.isAlive() || player.isDeadOrDying()
              || player.getAttackStrengthScale(0.5F) < 1.0F) {
            context.releaseBreakerClaim();
            return;
        }
        //Re-read the unit config so a config change cannot be paid with a stale snapshot.
        IModule<PhaseBreakerUnit> unit = edge.getEnabledModule(stack, ArmoryModules.PHASE_BREAKER_UNIT);
        if (unit == null) {
            context.releaseBreakerClaim();
            return;
        }
        int count = Math.max(1, Math.min(PhaseBreakerUnit.MAX_STACK_SIZE, unit.getInstalledCount()));
        PhaseBreakerUnit custom = unit.getCustomInstance();
        if (custom == null) {
            context.releaseBreakerClaim();
            return;
        }
        int shieldDamage = custom.getConfiguredShieldDamage(count);
        int interruptTicks = custom.getConfiguredBlockInterruptTicks(count);
        long unitCost = custom.getConfiguredEnergyCost(count);
        if ((shieldDamage <= 0 && interruptTicks <= 0) || unitCost <= 0
              || shieldDamage != context.getBreakerExtraShieldDamage()
              || interruptTicks != context.getBreakerInterruptTicks()
              || unitCost != context.getBreakerUnitCost()) {
            context.releaseBreakerClaim();
            return;
        }
        IEnergyContainer energy = StorageUtils.getEnergyContainer(stack, 0);
        if (energy == null) {
            context.releaseBreakerClaim();
            return;
        }
        long reservedForAmplification = Math.max(AtomicDisintegrationCombat.reservedForAttackAmplification(stack),
              context.getAmplificationReservation());
        context.reserveForAmplification(reservedForAmplification);
        //The higher priority unit reservation (the Temporal Overdrive Unit reserves its own cost before the legacy units
        //decide) is a cost of this very hit that is still unpaid at this stage. It is read live from AdvancedEnergy and kept
        //separate from the amplification reservation, so a temporal cost that its own post-damage stage already paid can never
        //be reserved a second time.
        long reservedForTemporal = AdvancedEnergy.preLegacyReserve(stack);
        long stored = energy.getEnergy();
        if (stored < reservedForAmplification || stored < reservedForAmplification + reservedForTemporal) {
            context.releaseBreakerClaim();
            return;
        }
        long availableAfterAmplification = stored - reservedForAmplification;
        //The final fraction decides whether the disintegration unit owes its cost: on a full block no damage is applied and
        //nothing is owed, on a partial block its cost is a prior claim the breaker has to leave available. A listener that
        //changed the event to a partial block after this candidate was recorded is therefore still accounted for.
        boolean fullBlock = event.getBlockedDamage() >= event.getOriginalBlockedDamage();
        long reservedForDisintegration = fullBlock ? 0L : disintegrationOwed(context);
        if (availableAfterAmplification < reservedForTemporal + reservedForDisintegration) {
            context.releaseBreakerClaim();
            return;
        }
        long availableForBreaker = availableAfterAmplification - reservedForTemporal - reservedForDisintegration;
        if (availableForBreaker < unitCost) {
            context.releaseBreakerClaim();
            return;
        }
        //Add only the extra shield durability damage on top of whatever vanilla already applies. The event clamps it to a
        //valid value and the native hurtCurrentlyUsedShield then wears and breaks the shield through the vanilla stack
        //handling, so the use item has to stay intact here. No cooldown, stop-use, broadcast or energy happens yet.
        event.setShieldDamage(event.shieldDamage() + shieldDamage);
        context.markBreakerPayable();
    }

    /**
     * Finishes the Shield Breaker effect once the damage sequence of the attack has finished.
     *
     * <p>Only a candidate accepted by {@link #finalizeShieldBlock(LivingShieldBlockEvent)} is payable. On success it pays
     * exactly the snapshotted cost, applies the exact configured cooldown on the snapshotted shield item, stops the use after
     * the native wear and broadcasts the native shield-disable entity event once. A candidate that was never accepted is
     * dropped without any cost, cooldown or stop-use.
     *
     * <p>Everything in this handler is order independent with the disintegration unit's own cleanup: it settles a different
     * claim of the same attack, charges without spending energy the disintegration unit still owes, and keeps the attack
     * amplification reservation available for its own late extraction.
     */
    @SubscribeEvent
    public static void onDamagePost(LivingDamageEvent.Post event) {
        DamageSource source = event.getSource();
        if (!source.is(DamageTypes.PLAYER_ATTACK)) {
            return;
        }
        LivingEntity target = event.getEntity();
        PrimaryAttackContext context = PrimaryAttackContext.breakerPendingFor(target, source);
        if (context == null) {
            //A settled attack leaves nothing behind; a different damage sequence is not this attack at all.
            return;
        }
        if (!context.isBreakerPayable()) {
            //The finalization step rejected this candidate (late cancellation, finally unblocked, unaffordable, ...).
            context.consumeBreaker();
            return;
        }
        LivingShieldBlockEvent shieldEvent = context.getBreakerShieldEvent();
        long unitCost = context.getBreakerUnitCost();
        int interruptTicks = context.getBreakerInterruptTicks();
        Item shieldItem = context.getBreakerShieldItem();
        Player player = context.getPlayer();
        //Snapshotting above happens before the claim is consumed, because settling the claim also drops the context.
        if (!context.consumeBreaker()) {
            return;
        }
        try {
            //The retained shield event is a snapshot of the finished dispatch and is safe for the cancel/blocked state, but
            //its getBlockedDamage() is min(dmgBlocked, container.getNewDamage()) and the container's mutable newDamage is
            //already zero after a full block, so it reports 0 exactly when the native wear did happen. The committed block
            //amount is therefore taken from the post event, whose blockedDamage was captured from that same event before
            //the block was subtracted from newDamage.
            if (shieldEvent == null || shieldEvent.isCanceled() || !shieldEvent.getBlocked()
                  || event.getBlockedDamage() <= 0.0F) {
                return;
            }
            if (shieldItem == null || player == null || !player.isAlive()) {
                return;
            }
            if (!(target instanceof Player blockingPlayer)) {
                return;
            }
            ItemStack weapon = player.getMainHandItem();
            if (weapon.isEmpty() || context.getWeapon() != weapon || !(weapon.getItem() instanceof AtomicEdgeItem)) {
                return;
            }
            IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
            if (energy == null) {
                return;
            }
            //The disintegration unit is owed only when positive post damage/absorption actually applied; the attack
            //amplification reservation always stays available for its own late extraction. Check the full amount before
            //extracting so a partial extract can never consume funds without a completed effect.
            float applied = event.getNewDamage() + event.getReduction(DamageContainer.Reduction.ABSORPTION);
            long adOwed = applied > 0.0F ? context.peekPendingCost() : 0L;
            long floor = context.getAmplificationReservation() + adOwed;
            if (energy.getEnergy() < floor + unitCost) {
                return;
            }
            if (energy.extract(unitCost, Action.EXECUTE, AutomationType.MANUAL) != unitCost) {
                return;
            }
            //Interrupt the block only for an applied effect: the target stops using the shield and the client stops the
            //shield pose, exactly like the native shield disable after its own cooldown. A shield-damage-only configuration
            //(zero interrupt) only wears the shield and leaves the block running.
            if (interruptTicks > 0) {
                blockingPlayer.getCooldowns().addCooldown(shieldItem, interruptTicks);
                blockingPlayer.stopUsingItem();
                blockingPlayer.level().broadcastEntityEvent(blockingPlayer, (byte) 30);
            }
        } finally {
            context.releaseAmplificationReservation();
        }
    }

    /**
     * Releases the attack amplification reservation of a finished attack at the latest possible stage.
     *
     * <p>The attack amplification unit charges in {@code AtomicEdgeItem#hurtEnemy}, which runs after the post-damage event of
     * the primary target. The reservation is only a floor for what the other units must leave available, so dropping it here
     * cannot let any unit of the same attack overspend, and it keeps a rejected or fully blocked hit from reserving energy
     * forever.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamagePostReservationRelease(LivingDamageEvent.Post event) {
        PrimaryAttackContext context = PrimaryAttackContext.activeFor(event.getEntity(), event.getSource());
        if (context != null) {
            context.releaseAmplificationReservation();
        }
    }

    /**
     * {@return the energy the disintegration unit already owes for this attack, or {@code 0} if it owes nothing}.
     *
     * <p>The disintegration unit only marks its cost pending once it has actually added its bonus to the damage sequence.
     * On a full shield block no damage is applied, so the disintegration unit never becomes pending and owes nothing; on a
     * partial block it is pending and its full configured cost is a prior claim the breaker has to leave available. This is
     * the deterministic disintegration-before-breaker preference when both cannot be funded.
     */
    private static long disintegrationOwed(PrimaryAttackContext context) {
        return context.peekPendingCost();
    }
}
