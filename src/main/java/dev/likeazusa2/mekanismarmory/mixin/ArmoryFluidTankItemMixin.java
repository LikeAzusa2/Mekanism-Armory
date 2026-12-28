package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks;
import mekanism.common.item.block.machine.ItemBlockFluidTank;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ItemBlockFluidTank.class, remap = false)
abstract class ArmoryFluidTankItemMixin {
    @ModifyExpressionValue(method = "addStats", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/FluidTankTier;getStorage()I"))
    private int armory$capacity(int original) {
        return this instanceof ArmoryTanks.TankItem item ? item.tanks().fluidCapacity() : original;
    }
}
