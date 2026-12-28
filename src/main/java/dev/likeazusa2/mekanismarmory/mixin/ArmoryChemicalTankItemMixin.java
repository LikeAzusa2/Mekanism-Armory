package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks;
import mekanism.common.item.block.ItemBlockChemicalTank;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ItemBlockChemicalTank.class, remap = false)
abstract class ArmoryChemicalTankItemMixin {
    @ModifyExpressionValue(method = "appendHoverText", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/ChemicalTankTier;getStorage()J"))
    private long armory$capacity(long original) {
        return this instanceof ArmoryTanks.TankItem item ? item.tanks().chemicalCapacity() : original;
    }
}
