package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaRemovalGuard;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityLookup.class, remap = false)
public abstract class OmegaEntityLookupMixin {
    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void armory$guardDirectLookupRemoval(EntityAccess entity, CallbackInfo ci) {
        if (OmegaRemovalGuard.vetoIndex(entity)) ci.cancel();
    }
}
