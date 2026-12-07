package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaRemovalGuard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;

import org.spongepowered.asm.mixin.Mixin;

/** This specific native operation legitimately removes visible indexes as chunk visibility changes. */
@Mixin(value = PersistentEntitySectionManager.class, remap = false)
public abstract class OmegaEntityManagerLifecycleMixin {
    @WrapMethod(method = "stopTracking")
    private void armory$nativeTrackingChange(EntityAccess entity, Operation<Void> original) {
        if (!(entity instanceof Entity real)) { original.call(entity); return; }
        try (var scope = OmegaRemovalGuard.allow(real, false)) { original.call(entity); }
    }
}
