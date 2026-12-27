package dev.likeazusa2.mekanismarmory.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import mekanism.client.render.transmitter.RenderLogisticalTransporter;
import mekanism.common.tile.transmitter.TileEntityLogisticalTransporterBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = RenderLogisticalTransporter.class, remap = false)
abstract class PipelineRenderMixin {
    @ModifyExpressionValue(method = "render", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/TransporterTier;getSpeed()I"))
    private int armory$interpolate(int original, TileEntityLogisticalTransporterBase tile) {
        var tier = ArmoryPipelines.tier(tile);
        return tier == null ? original : tier.speed.get();
    }
}
