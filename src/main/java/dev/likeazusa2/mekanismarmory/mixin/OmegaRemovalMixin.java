package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaRemovalGuard;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Prepaid veto before destructive removal. A refused payment runs the original operation in one entity-scoped
 * allow context so nested base/callback/lookup routes cannot re-charge. All non-destructive reasons pass.
 */
@Mixin(value = Entity.class, remap = false)
public abstract class OmegaRemovalMixin {

    @WrapMethod(method = "remove")
    private void mekanismarmory$vetoAnchorRemove(Entity.RemovalReason reason, Operation<Void> original) {
        Entity self = (Entity) (Object) this;
        if (OmegaRemovalGuard.veto(self, reason)) return;
        try (var scope = OmegaRemovalGuard.allow(self, true)) { original.call(reason); }
    }

    @WrapMethod(method = "setRemoved")
    private void mekanismarmory$vetoAnchorSetRemoved(Entity.RemovalReason reason, Operation<Void> original) {
        Entity self = (Entity) (Object) this;
        if (OmegaRemovalGuard.veto(self, reason)) return;
        try (var scope = OmegaRemovalGuard.allow(self, true)) { original.call(reason); }
    }
}
