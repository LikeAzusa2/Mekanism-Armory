package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaHealthSlot;
import net.minecraft.network.syncher.SyncedDataHolder;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Bind the actual slot once so set, force-set, assignValues and direct DataItem setters share a guard. */
@Mixin(value = SynchedEntityData.class, remap = false)
public abstract class OmegaSynchedHealthMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void armory$bindHealthSlot(SyncedDataHolder owner, SynchedEntityData.DataItem<?>[] items, CallbackInfo ci) {
        if (owner instanceof LivingEntity living) {
            var key = QuantumExecutionHealthAccessor.getHealthDataAccessor();
            ((OmegaHealthSlot) items[key.id()]).armory$bindHealthOwner(living);
        }
    }
}
