package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.TemporalOverdriveUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import java.util.ArrayDeque;
import java.util.Deque;
import mekanism.api.gear.IModule;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Combat integration for the Temporal Overdrive Unit.
 *
 * <p>The unit reserves its cost as soon as a direct primary attack of the Atomic Edge is recorded, before the legacy Atomic
 * Disintegration and Shield Breaker units decide what they can afford, and it pays that reserved cost in the first post-damage
 * stage of a valid hit. The attack does not have to be fully charged: the actual {@code Player#attack} path also hits with a
 * remaining cooldown and vanilla scales that damage, and the unit has to work exactly there. Only this unit is allowed to act
 * on such a partial swing; every other unit keeps its own full-charge requirement. This makes the documented energy priority
 * explicit: the native attack amplification reservation first, then this unit, then the legacy units, then the Phase
 * Penetration Unit, then the damage follow-up units.
 *
 * <p>The hurt invulnerability bypass is granted to exactly one native hurt call of the recorded attack. The actual state
 * change lives in the {@code dev.likeazusa2.mekanismarmory.mixin.TemporalHurtScopeCombat} mixin, which wraps {@code LivingEntity#hurt} and
 * restores the pre-existing damage state of the target immediately afterwards, so no other attack, sweep victim, projectile,
 * mob attack or secondary effect inherited from this break. Absolute invulnerability, PvP rules, shield blocks, absorption,
 * totems and cancellation are all left to the native pipeline.
 *
 * <p>The added attack speed is not handled here: it is a live item attribute modifier of
 * {@link TemporalOverdriveUnit#adjustAttributes}, so it exists exactly while the unit is enabled, installed and affordable and
 * is never written into an entity.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class TemporalOverdriveCombat {

    private TemporalOverdriveCombat() {
    }

    /**
     * Reserves the cost of this unit for the recorded attack and marks the attack as being allowed to break the hurt
     * invulnerability window.
     *
     * <p>Any direct primary attack of the Atomic Edge qualifies, whether it is fully charged or still on cooldown: the reported
     * bug was that the full-charge gate of this method made the bypass unreachable for the fast, partially charged swings a
     * boosted weapon actually performs, while the target was inside its invulnerability window. Only this unit drops that gate;
     * every other unit keeps its own full-charge check. The complete cost has to be available on top of the native attack
     * amplification reservation, otherwise the unit stays completely inactive for this attack and nothing is reserved, added,
     * broken or charged.
     *
     * @param snapshot recorded attack of the current thread
     */
    static void arm(AdvancedCombatEvents.AttackSnapshot snapshot) {
        Player player = snapshot.player();
        LivingEntity target = snapshot.target();
        if (player == null || target == null) {
            return;
        }
        ItemStack stack = snapshot.weapon();
        if (!(stack.getItem() instanceof AtomicEdgeItem edge)) {
            return;
        }
        IModule<TemporalOverdriveUnit> unit = edge.getEnabledModule(stack, ArmoryModules.TEMPORAL_OVERDRIVE_UNIT);
        if (unit == null) {
            return;
        }
        int count = Math.max(1, Math.min(TemporalOverdriveUnit.MAX_STACK_SIZE, unit.getInstalledCount()));
        TemporalOverdriveUnit custom = unit.getCustomInstance();
        if (custom == null) {
            return;
        }
        long cost = custom.getConfiguredEnergyCost(count);
        //Either subeffect may be configured off: a speed-only unit without the bypass and a bypass-only unit without added
        //speed both engage and pay their own share. With both switched off the configured price is zero, so the unit stays
        //completely inactive and reserves nothing.
        if (cost <= 0L || !custom.hasAnyEffect(count)) {
            return;
        }
        if (AdvancedEnergy.availableBeforeReservation(stack) < cost) {
            return;
        }
        //The running window is read from the primary target while the attack is recorded, so a re-entrant hit of another
        //player can be evaluated against that very window instead of the one this hit is about to clear
        snapshot.recordWindow(target.invulnerableTime);
        snapshot.engageTemporal(cost);
    }

    /**
     * Grants the hurt invulnerability bypass of the recorded attack to exactly one native hurt call.
     *
     * <p>Called by the {@code dev.likeazusa2.mekanismarmory.mixin.TemporalHurtScopeCombat} mixin before the native {@code LivingEntity#hurt}
     * runs. The attack, the target, the attack tick, the main-hand stack and the direct player attack source all have to match,
     * and the native hurt frame of <em>this</em> call has to be the pending frame of the attack. The bypass is therefore bound
     * to the identity of one native call: a raw re-entrant hurt of the same target and source that was opened from inside that
     * call gets its own frame and can never take the bypass of the outer hit.
     *
     * <p>Public only because the mixin lives in the dedicated {@code dev.likeazusa2.mekanismarmory.mixin} package: it is the narrowest
     * bridge for that one call, not a supported API of the unit.
     *
     * @param frame  native hurt frame of the call that is about to run
     * @param target entity that is about to be hurt
     * @param source damage source of that hurt call
     *
     * @return {@code true} if this hurt call may bypass the regular invulnerability window of the target
     */
    public static boolean consumeBypass(AdvancedCombatEvents.HurtFrame frame, LivingEntity target, DamageSource source) {
        //The frame itself is the association: only the attack bound to this exact native call can grant its bypass, so no
        //snapshot is guessed from a thread-local that may already belong to an outer or nested hit
        AdvancedCombatEvents.AttackSnapshot snapshot = frame.attack();
        if (snapshot == null || !snapshot.isTemporalEngaged() || !snapshot.matchesHurt(target, source)) {
            return false;
        }
        //The bypass is a separately switchable subeffect: re-read the live boolean of the very weapon and module so switching
        //it off takes effect immediately, even for an attack that was already reserved earlier in the same tick.
        if (!bypassEnabled(snapshot.weapon())) {
            return false;
        }
        if (AdvancedCombatEvents.currentPrimaryHurt() != frame || frame.isClaimed()) {
            return false;
        }
        frame.claim();
        return true;
    }

    /**
     * {@return the bypass scope this thread currently runs for the given target, or {@code null} if none}.
     *
     * <p>Public only as the narrow bridge for the mixin of the dedicated mixin package. The stack is searched from the innermost
     * scope outwards but only for exactly this target, so a nested native hit of another entity never sees or exposes the
     * damage state of a bypassing hit of a different target. A plain {@code null} makes the mixin a pass-through, so an ordinary
     * primary hit keeps its native new invulnerability window.
     *
     * @param target entity that is about to be hurt
     */
    @Nullable
    public static TemporalScope activeScopeFor(LivingEntity target) {
        for (TemporalScope scope : SCOPES.get()) {
            if (scope.target == target) {
                return scope;
            }
        }
        return null;
    }

    /**
     * Opens the bypass scope of one native call and pushes it on the per-thread stack, so a nested native hurt of the same
     * target can expose the original damage state instead of the cleared one.
     */
    public static TemporalScope pushBypassScope(LivingEntity target, float lastHurt, int invulnerableTime, int hurtTime,
          int hurtDuration) {
        TemporalScope scope = new TemporalScope(target, lastHurt, invulnerableTime, hurtTime, hurtDuration);
        SCOPES.get().push(scope);
        return scope;
    }

    /**
     * Removes exactly the given scope after its native hurt call returned or threw. A scope that was never pushed is never
     * removed, so an ending call can never pop the scope of an outer call.
     *
     * @param scope scope returned by {@link #pushBypassScope}
     */
    public static void popBypassScope(TemporalScope scope) {
        Deque<TemporalScope> scopes = SCOPES.get();
        scopes.remove(scope);
        if (scopes.isEmpty()) {
            SCOPES.remove();
        }
    }

    /**
     * {@return whether the configured invulnerability bypass of the given weapon is currently enabled}.
     *
     * <p>Read live from the enabled unit and its current custom instance, so a tweaker change is honoured for the next native
     * hurt call without any cached snapshot. A missing or disabled module denies the bypass.
     *
     * @param stack weapon stack of the recorded attack
     */
    private static boolean bypassEnabled(ItemStack stack) {
        if (!(stack.getItem() instanceof AtomicEdgeItem edge)) {
            return false;
        }
        IModule<TemporalOverdriveUnit> unit = edge.getEnabledModule(stack, ArmoryModules.TEMPORAL_OVERDRIVE_UNIT);
        if (unit == null) {
            return false;
        }
        TemporalOverdriveUnit custom = unit.getCustomInstance();
        return custom != null && custom.isBypassEnabled();
    }

    /**
     * Pays the reserved cost of this unit in the first post-damage stage of the attack.
     *
     * <p>High priority so the payment happens before the legacy units extract their own claims in their normal-priority
     * handlers, which is the documented energy order. The reservation is dropped right before the payment, so the amount is
     * available again for the extraction itself and the legacy units see the remaining energy. A hit that applied neither
     * health damage nor absorption releases the reservation without charging anything, and a re-entrant raw hit of the same
     * target is excluded from paying through the exact native hurt frame of the attack it belongs to.
     *
     * <p>Cancelled or rejected hits leave the charge alone by not calling it, and a re-entrant hit of the same target can never
     * pay or settle the attack it was re-entered from.
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onDamagePost(LivingDamageEvent.Post event) {
        if (AdvancedCombatEvents.isSecondary()) {
            return;
        }
        //The payment belongs to the exact native hurt call of the recorded attack: the current top frame has to be the
        //attack's own primary frame and the event has to carry exactly the target and source of that frame. The flag the
        //later shared stage sets is deliberately not consulted here, because at HIGH it has not run yet and a flag from an
        //earlier hit of the same attack must never decide this payment.
        AdvancedCombatEvents.HurtFrame frame = AdvancedCombatEvents.currentPrimaryHurt();
        if (frame == null) {
            return;
        }
        AdvancedCombatEvents.AttackSnapshot snapshot = frame.attack();
        if (snapshot == null || !snapshot.isTemporalEngaged()) {
            //A raw re-entrant hurt of the same target and source owns no frame of this attack and never pays for it
            return;
        }
        if (snapshot.target() != event.getEntity() || snapshot.source() != event.getSource()) {
            return;
        }
        Player player = snapshot.player();
        if (player == null || player.getMainHandItem() != snapshot.weapon()) {
            return;
        }
        if (snapshot.isTemporalPaid() || snapshot.isPosted()) {
            //Already settled by this exact hit
            return;
        }
        long cost = snapshot.temporalCost();
        double applied = event.getNewDamage() + event.getReduction(DamageContainer.Reduction.ABSORPTION);
        snapshot.markTemporalPaid();
        //Release only the temporal reservation: the native amplification floor has to stay reserved for the late extraction
        //of this very attack until the shared dispatcher finishes
        snapshot.releaseReservation();
        if (applied <= 0.0D || cost <= 0L) {
            //A fully blocked or otherwise void hit: the reservation is released and nothing is charged
            return;
        }
        AdvancedEnergy.tryPay(snapshot.weapon(), cost);
    }

    /**
     * Per-thread stack of the bypass scopes that are currently running a native {@code LivingEntity#hurt} call.
     *
     * <p>This is the state bridge used by the {@code dev.likeazusa2.mekanismarmory.mixin.TemporalHurtScopeCombat} mixin. The mixin itself
     * owns the protected {@code lastHurt} field and the public {@code invulnerableTime}/{@code hurtTime}/{@code hurtDuration}
     * fields, so it reads and writes them; this helper only remembers the original four values of a bypassing hit, so a nested
     * native hurt of the <em>same</em> target can temporarily expose those original values for its whole native call instead of
     * inheriting the cleared window of the outer hit.
     */
    private static final ThreadLocal<Deque<TemporalScope>> SCOPES = ThreadLocal.withInitial(ArrayDeque::new);

    /**
     * Original damage state of one bypassing native hurt call, kept so a nested native hurt of the same target can restore it.
     *
     * <p>The damage state of the native call is expressed through four accessors, so the mixin can expose the original fields
     * for a nested call and re-apply the bypassing working state afterwards without sharing field storage between calls.
     */
    public static final class TemporalScope {

        private final LivingEntity target;
        private final float lastHurt;
        private final int invulnerableTime;
        private final int hurtTime;
        private final int hurtDuration;

        private TemporalScope(LivingEntity target, float lastHurt, int invulnerableTime, int hurtTime, int hurtDuration) {
            this.target = target;
            this.lastHurt = lastHurt;
            this.invulnerableTime = invulnerableTime;
            this.hurtTime = hurtTime;
            this.hurtDuration = hurtDuration;
        }

        /**
         * {@return the target this scope was opened for}; public because the mixin of the dedicated mixin package queries it.
         */
        public LivingEntity target() {
            return target;
        }

        public float lastHurt() {
            return lastHurt;
        }

        public int invulnerableTime() {
            return invulnerableTime;
        }

        public int hurtTime() {
            return hurtTime;
        }

        public int hurtDuration() {
            return hurtDuration;
        }
    }
}
