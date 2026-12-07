package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.combat.AdvancedCombatEvents;
import dev.likeazusa2.mekanismarmory.common.combat.TemporalOverdriveCombat;
import dev.likeazusa2.mekanismarmory.common.combat.TemporalOverdriveCombat.TemporalScope;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Hurt scope of the Temporal Overdrive Unit: lets exactly one recorded primary hit of the unit pass an existing hurt
 * invulnerability window and restores the previous damage state of the target immediately afterwards.
 *
 * <p>The fixed vanilla {@code LivingEntity#hurt} sequence checks the remaining invulnerability window after the incoming and
 * shield stages and returns early for a hit that is not stronger than the last one, then writes the new
 * {@code lastHurt}/{@code invulnerableTime} before the actual damage, and the hurt animation time afterwards. Clearing the
 * window right before the native call is therefore the only place that can make one hit pass without touching the damage
 * pipeline itself - armor, resistance, protection, absorption, shields, totems and death handling all stay vanilla.
 *
 * <p>This class lives in the dedicated {@code dev.likeazusa2.mekanismarmory.mixin} package, because the fixed Sponge Mixin
 * {@code MixinProcessor#applyMixins} throws {@code IllegalClassLoadError} for any class that is loaded directly and lies in a
 * configured mixin package but is not itself a mixin. Placing it in a normal combat package (or making the whole mod the mixin
 * package) would therefore break class loading; the shared {@code mekanismarmory.mixins.json} only lists this class by its
 * simple name.
 *
 * <p>Every native {@code hurt} call of this thread opens exactly one frame from
 * {@link AdvancedCombatEvents#beginHurt(LivingEntity, DamageSource)} and closes that very frame in its {@code finally} block,
 * whatever the target, source or outcome of the call was. A nested native hurt therefore always has a frame of its own and can
 * never take, reuse or release the frame of an outer call.
 *
 * <p>The cases handled are:
 * <ul>
 * <li><b>Bypassing hit</b> (the recorded hit of the unit that claimed the bypass): the original four damage fields are saved,
 * the window is cleared for the native call, and the original four fields are restored in a {@code finally} block - whether
 * the hit succeeded, was cancelled, rejected or threw. A native hit that did not claim the bypass is a pass-through and keeps
 * its native new invulnerability window.</li>
 * <li><b>Nested native hurt</b> while a bypassing hit of the same target is running (a re-entrant arrow, another player's
 * native attack from an incoming-damage listener, or a raw re-entrant hit of the same source): the original four fields of the
 * bypassing hit are exposed for the whole nested native call - so the nested hit is evaluated against its real window and
 * never inherits the cleared one - and the working state of the outer hit is restored afterwards. A nested hit of another
 * target never sees the fields of that scope at all.</li>
 * <li><b>Everything else</b>: a plain pass-through to the native method, which keeps the native new damage state.</li>
 * </ul>
 */
@Mixin(LivingEntity.class)
public abstract class TemporalHurtScopeCombat {

    @Shadow
    protected float lastHurt;

    @WrapMethod(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z")
    private boolean mekanismarmory$hurtTemporalScope(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity self = (LivingEntity) (Object) this;
        //Exactly one frame per native call, closed by this very call in the finally block below
        AdvancedCombatEvents.HurtFrame frame = AdvancedCombatEvents.beginHurt(self, source);
        try {
            return mekanismarmory$runScoped(self, source, amount, original, frame);
        } finally {
            AdvancedCombatEvents.endHurt(frame);
        }
    }

    /**
     * Runs the native call once with the one damage state that is correct for this call.
     *
     * <p>The order is: read the state this call entered with, expose the real state of a running bypassing hit of the
     * <em>same</em> target (if any), then let this exact frame claim the bypass, then - only for a real running window - clear
     * the window for the native call and restore its own original state afterwards. A plain hit never touches the fields, so a
     * native new invulnerability window survives; a nested hit of a same-target bypassing hit hands the working state of that
     * outer hit back in this method's {@code finally} block.
     */
    private boolean mekanismarmory$runScoped(LivingEntity self, DamageSource source, float amount, Operation<Boolean> original,
          AdvancedCombatEvents.HurtFrame frame) {
        //Working damage state this call entered with; only a same-target outer bypassing hit hands it back afterwards
        int workingInvulnerableTime = self.invulnerableTime;
        float workingLastHurt = this.lastHurt;
        int workingHurtTime = self.hurtTime;
        int workingHurtDuration = self.hurtDuration;
        //Scoped by target: the bypass state of another entity is never exposed to this call
        TemporalScope outer = TemporalOverdriveCombat.activeScopeFor(self);
        TemporalScope own = null;
        try {
            if (outer != null) {
                //A nested native hit of the same target is evaluated against the real window of that hit, not the cleared one
                self.invulnerableTime = outer.invulnerableTime();
                this.lastHurt = outer.lastHurt();
                self.hurtTime = outer.hurtTime();
                self.hurtDuration = outer.hurtDuration();
            }
            //The bypass belongs to the exact native call of the recorded attack, so a raw re-entrant hit of the same target
            //and source - which owns its own frame - can never take it from the outer hit
            if (TemporalOverdriveCombat.consumeBypass(frame, self, source) && self.invulnerableTime > 10) {
                //Save the original four fields of this call, publish them for a nested call of this target, and clear only the
                //working window the native method reads
                own = TemporalOverdriveCombat.pushBypassScope(self, this.lastHurt, self.invulnerableTime, self.hurtTime,
                      self.hurtDuration);
                self.invulnerableTime = 0;
                this.lastHurt = 0.0F;
            }
            return original.call(source, amount);
        } finally {
            if (own != null) {
                //Pop exactly this call's scope, then put its original four fields back, whether the hit succeeded or not
                TemporalOverdriveCombat.popBypassScope(own);
                self.invulnerableTime = own.invulnerableTime();
                this.lastHurt = own.lastHurt();
                self.hurtTime = own.hurtTime();
                self.hurtDuration = own.hurtDuration();
            }
            if (outer != null) {
                //Give the outer bypassing hit of this target its working damage state back
                self.invulnerableTime = workingInvulnerableTime;
                this.lastHurt = workingLastHurt;
                self.hurtTime = workingHurtTime;
                self.hurtDuration = workingHurtDuration;
            }
        }
    }
}
