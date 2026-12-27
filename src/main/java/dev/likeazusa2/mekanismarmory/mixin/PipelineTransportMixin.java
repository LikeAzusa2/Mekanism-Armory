package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import mekanism.common.content.network.transmitter.LogisticalTransporterBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(value = LogisticalTransporterBase.class, remap = false)
abstract class PipelineTransportMixin {
    private static final String SPEED = "Lmekanism/common/tier/TransporterTier;getSpeed()I";

    @ModifyExpressionValue(method = {"onUpdateClient", "onUpdateServer"}, require = 2, at = @At(value = "INVOKE", target = SPEED))
    private int armory$movement(int original) {
        var tier = ArmoryPipelines.tier(((LogisticalTransporterBase) (Object) this).getTransmitterTile());
        return tier == null ? original : tier.speed.get();
    }

    // Keep the common reference speed in the numerator, including for mixed routes.
    @ModifyExpressionValue(method = "getCost", at = @At(value = "INVOKE", target = SPEED, ordinal = 1))
    private int armory$routeSpeed(int original) {
        return armory$movement(original);
    }

    @ModifyConstant(method = "onUpdateServer", constant = @Constant(intValue = 10), allow = 1)
    private int armory$successfulPull(int original) {
        var tier = ArmoryPipelines.tier(((LogisticalTransporterBase) (Object) this).getTransmitterTile());
        return tier == null ? original : tier.interval.get() - 1;
    }
}
