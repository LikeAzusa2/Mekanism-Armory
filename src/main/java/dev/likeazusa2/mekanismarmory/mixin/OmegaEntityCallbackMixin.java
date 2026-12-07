package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaRemovalGuard;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Cancel before any section/lookup/ticking side effect. Never rebuild an entity that was already removed. */
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback", remap = false)
public abstract class OmegaEntityCallbackMixin {
    @Shadow @Final private Entity realEntity;

    @WrapMethod(method = "onRemove")
    private void armory$guardCallback(Entity.RemovalReason reason, Operation<Void> original) {
        if (realEntity == null) { original.call(reason); return; }
        if (OmegaRemovalGuard.veto(realEntity, reason)) return;
        try (var scope = OmegaRemovalGuard.allow(realEntity, true)) { original.call(reason); }
    }

    @WrapMethod(method = "onMove")
    private void armory$normalSectionMove(Operation<Void> original) {
        if (realEntity == null) { original.call(); return; }
        try (var scope = OmegaRemovalGuard.allow(realEntity, false)) { original.call(); }
    }
}
