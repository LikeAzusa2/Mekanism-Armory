package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import java.util.function.DoubleSupplier;
import mekanism.common.content.network.transmitter.ThermodynamicConductor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = ThermodynamicConductor.class, remap = false)
abstract class PipelineHeatMixin {
    @ModifyArg(method = "<init>", index = 2,
          at = @At(value = "INVOKE", target = "Lmekanism/common/capabilities/heat/VariableHeatCapacitor;create"))
    private DoubleSupplier armory$insulation(DoubleSupplier original) {
        var tier = ArmoryPipelines.tier(((ThermodynamicConductor) (Object) this).getTransmitterTile());
        return tier == null ? original : () -> tier.insulation.get();
    }
}
