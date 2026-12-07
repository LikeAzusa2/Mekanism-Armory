package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaIntegrity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Entity.class, remap = false)
public abstract class OmegaRemovedReadMixin {
    @Inject(method = {"isRemoved", "getRemovalReason"}, at = @At("HEAD"))
    private void armory$validatePendingRemoval(CallbackInfoReturnable<?> cir) {
        if ((Object) this instanceof LivingEntity living) OmegaIntegrity.reconcile(living);
    }
}
