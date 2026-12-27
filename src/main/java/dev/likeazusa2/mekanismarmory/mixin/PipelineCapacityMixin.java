package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import dev.likeazusa2.mekanismarmory.common.transmitter.FluidMergeValidator;
import mekanism.common.content.network.transmitter.*;
import mekanism.common.lib.transmitter.CompatibleTransmitterValidator.CompatibleFluidTransmitterValidator;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The same getter sizes the local buffer during construction and contributes to the native network sum. */
@Mixin(value = {UniversalCable.class, MechanicalPipe.class, PressurizedTube.class}, remap = false)
abstract class PipelineCapacityMixin {
    @ModifyReturnValue(method = "getCapacity", at = @At("RETURN"))
    private long armory$capacity(long original) {
        var segment = (Transmitter<?, ?, ?>) (Object) this;
        var tier = ArmoryPipelines.tier(segment.getTransmitterTile());
        if (tier == null) return original;
        if (segment instanceof UniversalCable) return tier.energy.get();
        if (segment instanceof MechanicalPipe) return tier.fluid.get();
        return tier.chemical.get();
    }
}

@Mixin(value = MechanicalPipe.class, remap = false)
abstract class PipelineFluidMixin {
    // The first orphan may be a vanilla segment even when the rest are Armory pipes.
    @Redirect(method = "getNewOrphanValidator", at = @At(value = "NEW",
          target = "mekanism/common/lib/transmitter/CompatibleTransmitterValidator$CompatibleFluidTransmitterValidator"))
    private CompatibleFluidTransmitterValidator armory$mergeGuard(MechanicalPipe start) {
        return new FluidMergeValidator(start);
    }

    @ModifyExpressionValue(method = "getAvailablePull", require = 2,
          at = @At(value = "INVOKE", target = "Lmekanism/common/tier/PipeTier;getPipePullAmount()I"))
    private int armory$fluidPull(int original) {
        var tier = ArmoryPipelines.tier(((MechanicalPipe) (Object) this).getTransmitterTile());
        return tier == null ? original : tier.fluidPull.get();
    }
}

@Mixin(value = PressurizedTube.class, remap = false)
abstract class PipelineChemicalMixin {
    @ModifyExpressionValue(method = "getAvailablePull", require = 2,
          at = @At(value = "INVOKE", target = "Lmekanism/common/tier/TubeTier;getTubePullAmount()J"))
    private long armory$chemicalPull(long original) {
        var tier = ArmoryPipelines.tier(((PressurizedTube) (Object) this).getTransmitterTile());
        return tier == null ? original : tier.chemicalPull.get();
    }
}
