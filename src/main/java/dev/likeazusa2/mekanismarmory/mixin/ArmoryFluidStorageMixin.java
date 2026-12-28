package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks;
import mekanism.common.capabilities.fluid.FluidTankFluidTank;
import mekanism.common.tile.TileEntityFluidTank;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

// Keep the native overflow-to-the-tank-above and bucket logic.
@Mixin(value = FluidTankFluidTank.class, remap = false)
abstract class ArmoryFluidStorageMixin {
    @Shadow @Final private TileEntityFluidTank tile;

    @ModifyExpressionValue(method = "<init>", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/FluidTankTier;getStorage()I"))
    private static int armory$capacity(int original, TileEntityFluidTank owner) {
        var tanks = ArmoryTanks.of(owner.getBlockState().getBlock());
        return tanks == null ? original : tanks.fluidCapacity();
    }

    @ModifyExpressionValue(method = {"getInsertRate", "getExtractRate"}, require = 2,
          at = @At(value = "INVOKE", target = "Ljava/util/function/IntSupplier;getAsInt()I"))
    private int armory$internalRate(int original) {
        var tanks = ArmoryTanks.of(tile.getBlockState().getBlock());
        return tanks == null ? original : tanks.fluidRate();
    }
}
