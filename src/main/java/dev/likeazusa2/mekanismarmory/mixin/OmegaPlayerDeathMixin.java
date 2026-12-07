package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaIntegrity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Player overrides run death side effects before reaching LivingEntity. */
@Mixin(value = {Player.class, ServerPlayer.class}, remap = false)
public abstract class OmegaPlayerDeathMixin {
    @Inject(method = "die", at = @At("HEAD"), cancellable = true)
    private void armory$beforePlayerDeath(DamageSource source, CallbackInfo ci) {
        if (OmegaDefense.preventDeath((LivingEntity) (Object) this, source)) ci.cancel();
    }

    @Inject(method = "die", at = @At("RETURN"))
    private void armory$acceptNativePlayerDeath(DamageSource source, CallbackInfo ci) {
        OmegaIntegrity.acceptedDeath((LivingEntity) (Object) this);
    }
}
