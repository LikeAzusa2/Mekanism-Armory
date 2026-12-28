package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks;
import mekanism.common.tile.TileEntityFluidTank;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = TileEntityFluidTank.class, remap = false)
abstract class ArmoryFluidTankMixin {
    @ModifyExpressionValue(method = "onUpdateServer", require = 2,
          at = @At(value = "INVOKE", target = "Lmekanism/common/tier/FluidTankTier;getOutput()I"))
    private int armory$ejection(int original) {
        var tanks = ArmoryTanks.of(((TileEntityFluidTank) (Object) this).getBlockState().getBlock());
        return tanks == null ? original : tanks.fluidRate();
    }
}
