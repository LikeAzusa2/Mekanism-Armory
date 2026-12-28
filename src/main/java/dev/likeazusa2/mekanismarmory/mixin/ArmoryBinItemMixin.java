package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage;
import mekanism.common.item.block.ItemBlockBin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ItemBlockBin.class, remap = false)
abstract class ArmoryBinItemMixin {
    @ModifyExpressionValue(method = "addStats", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/BinTier;getStorage()I"))
    private int armory$binCapacity(int original) {
        return this instanceof ArmoryStorage.StorageItem item ? item.storage().binCapacity() : original;
    }
}
