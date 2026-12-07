package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaRemovalGuard;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

/** Veto Player.remove before both native removal and menu cleanup; base/callback calls share its scope. */
@Mixin(value = Player.class, remap = false)
public abstract class OmegaPlayerRemovalMixin {

    @WrapMethod(method = "remove")
    private void mekanismarmory$vetoAnchorPlayerRemove(Entity.RemovalReason reason, Operation<Void> original) {
        Entity self = (Entity) (Object) this;
        if (OmegaRemovalGuard.veto(self, reason)) return;
        try (var scope = OmegaRemovalGuard.allow(self, true)) { original.call(reason); }
    }
}
