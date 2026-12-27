package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.ItemTransit;
import mekanism.common.content.transporter.TransporterPathfinder;
import mekanism.common.content.transporter.TransporterStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = TransporterPathfinder.Pathfinder.class, remap = false)
abstract class ItemTransitPathMixin {
    @Shadow @Final private TransporterStack transportStack;

    // Mek calls canEmitTo only after our DestChecker has approved the precise inventory and face.
    @ModifyExpressionValue(method = "isValidDestination", at = @At(value = "INVOKE",
          target = "Lmekanism/common/content/network/transmitter/LogisticalTransporterBase;canEmitTo(Lnet/minecraft/core/Direction;)Z"))
    private boolean armory$managedOutput(boolean original) {
        return original || ((ItemTransit.Carrier) transportStack).armory$route() != null;
    }
}
