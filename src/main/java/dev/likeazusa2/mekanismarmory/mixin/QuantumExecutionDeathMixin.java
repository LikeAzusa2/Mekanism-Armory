package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.combat.QuantumExecutionDeathLogic;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Native death scope of the Quantum Judgment Unit.
 *
 * <h2>What is overridden</h2>
 * {@code LivingEntity#die} starts with {@code CommonHooks.onLivingDeath(...)} and returns early when that call reports a
 * cancelled event. A strong death of the unit has to survive a {@code LivingDeathEvent} listener that would cancel the death
 * of the exact target, so the boolean result of that <em>single</em> expression is replaced with {@code false} - and only while
 * the exact attempt of {@link QuantumExecutionDeathLogic} is running for this exact target and this exact damage source
 * instance. Every other entity, source and death observes the unmodified result of the event bus, and no listener is removed,
 * reordered or suppressed. A scoped HONOR_VETO attempt (Nullpoint) retains the original cancelled flag.
 *
 * <h2>Attacker credit</h2>
 * The native body reads {@code getKillCredit()} - that is {@code lastHurtByPlayer} - to award kill score and to feed the loot
 * pipeline. The unit records that credit right after the death-event expression was evaluated and before the body continues,
 * so kill score, loot luck and experience of the verdict stay native.
 *
 * <h2>Confirmation</h2>
 * The native body ends with {@code setPose(Pose.DYING)}, and {@code ServerPlayer} reaches the same point after it stored its
 * last death location. Reaching that statement is the native confirmation of a completed death, so the attempt is marked
 * confirmed exactly there. A subclass that never reaches it - because it refuses to call the native method at all - stays
 * unconfirmed and is rolled back by the logic class instead of being force-removed. The dragon keeps its own inherited
 * {@code die} and its native {@code tickDeath} animation untouched.
 *
 * <p>The mixin never changes a health value, never removes an entity and never touches the death of a non-scoped target.
 */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class QuantumExecutionDeathMixin {

    /**
     * Overrides the cancelled result of {@code CommonHooks#onLivingDeath} for exactly one scoped attempt and records the
     * attacker credit of a death that is allowed to proceed.
     *
     * @param canceled the unmodified result of the native death event dispatch
     * @param source   damage source of this death
     *
     * @return the effective cancelled flag of this death
     */
    @ModifyExpressionValue(method = "die", at = @At(value = "INVOKE",
          target = "Lnet/neoforged/neoforge/common/CommonHooks;onLivingDeath(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean mekanismarmory$scopeQuantumDeath(boolean canceled, DamageSource source) {
        LivingEntity self = (LivingEntity) (Object) this;
        boolean scoped = QuantumExecutionDeathLogic.overridesDeathVeto(self, source);
        if (scoped) {
            //The verdict is a strong death: a cancelled event of exactly this target must not stop it
            canceled = false;
        }
        if (!canceled) {
            //Runs after the event and before the native body reads getKillCredit(), so credit, score and loot stay intact
            QuantumExecutionDeathLogic.recordDeathCredit(self, source);
        }
        return canceled;
    }

    /**
     * Marks the exact scoped attempt as confirmed once the native death reached its own final pose change.
     *
     * @param source damage source of this death
     * @param ci     callback of the injection
     */
    @Inject(method = "die", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
          target = "Lnet/minecraft/world/entity/LivingEntity;setPose(Lnet/minecraft/world/entity/Pose;)V"))
    private void mekanismarmory$confirmQuantumDeath(DamageSource source, CallbackInfo ci) {
        QuantumExecutionDeathLogic.confirmDeath((LivingEntity) (Object) this, source);
    }
}
