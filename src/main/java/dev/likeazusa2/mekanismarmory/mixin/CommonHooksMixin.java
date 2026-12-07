package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.combat.PhaseBreakerCombat;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Minimal bridge over the fixed NeoForge 21.1.268 shield-block dispatch gap.
 *
 * <p>NeoForge posts {@link LivingShieldBlockEvent} inside {@code CommonHooks#onDamageBlock} and then returns it to
 * {@code LivingEntity#hurt}, which reads {@code getBlocked()}, {@code shieldDamage()} and {@code getBlockedDamage()} without
 * consulting {@code isCanceled()}. There is no event priority or post-dispatch listener above {@code LOWEST}, so a listener
 * registered after the Shield Breaker Unit at {@code LOWEST} can still cancel the event after the unit has already seen it.
 * This injection runs exactly once when every shield listener has returned and before the native shield wear, and lets the
 * unit finalize its candidate against the completed event. It only ever modifies the returned event through
 * {@link PhaseBreakerCombat#finalizeShieldBlock(LivingShieldBlockEvent)}; the event itself is not replaced and native damage
 * is not cancelled.
 */
@Mixin(value = CommonHooks.class, remap = false)
public class CommonHooksMixin {

    @Inject(method = "onDamageBlock", at = @At("RETURN"), remap = false)
    private static void mekanismarmory$finalizeShieldBlock(LivingEntity blocker, DamageContainer container, boolean originalBlocked,
          CallbackInfoReturnable<LivingShieldBlockEvent> cir) {
        PhaseBreakerCombat.finalizeShieldBlock(cir.getReturnValue());
    }
}
