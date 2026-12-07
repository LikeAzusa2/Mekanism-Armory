package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.gun.GunDamage;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/** Preserve the actual native result when a dragon part's own method discards reallyHurt's boolean. */
@Mixin(LivingEntity.class)
public abstract class RifleNativeDamageMixin {
    @WrapMethod(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z")
    private boolean mekanismarmory$observeRifleResult(DamageSource source, float amount, Operation<Boolean> original) {
        GunDamage.NativeHit hit = GunDamage.claimNativeHit((LivingEntity) (Object) this, source);
        boolean accepted = original.call(source, amount);
        if (hit != null) hit.complete(accepted);
        return accepted;
    }
}
