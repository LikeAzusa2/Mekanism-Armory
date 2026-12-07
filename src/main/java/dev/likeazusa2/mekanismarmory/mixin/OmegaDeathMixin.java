package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaIntegrity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Continuity Anchor veto of a native death.
 *
 * <p>{@code LivingEntity#die} is the single native entry of a real death: an ordinary lethal hit, a direct {@code die} call and a
 * command {@code /kill} all end there. The anchor is offered at the head of the method, before anything of the death has run, so a
 * covered wearer simply keeps playing with the exact health it had. A veto here leaves the death message, the death event, the
 * drops and the removal untouched, because none of them was reached.
 *
 * <p>Only a wearer with an enabled Continuity Anchor and an affordable {@code 64 MJ} payment is vetoed. Everything else - every
 * other entity, every unequipped entity, every refused payment - continues the native death exactly as before.
 */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class OmegaDeathMixin {

    @Inject(method = "die", at = @At("HEAD"), cancellable = true)
    private void mekanismarmory$vetoAnchorDeath(DamageSource source, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (OmegaDefense.preventDeath(self, source)) {
            ci.cancel();
        }
    }

    @Inject(method = "die", at = @At("RETURN"))
    private void armory$acceptNativeDeath(DamageSource source, CallbackInfo ci) {
        OmegaIntegrity.acceptedDeath((LivingEntity) (Object) this);
    }
}
