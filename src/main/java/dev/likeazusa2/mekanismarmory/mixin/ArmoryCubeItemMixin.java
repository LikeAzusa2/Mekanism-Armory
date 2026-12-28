package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage;
import mekanism.common.item.block.ItemBlockEnergyCube;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ItemBlockEnergyCube.class, remap = false)
abstract class ArmoryCubeItemMixin {
    @ModifyExpressionValue(method = "appendHoverText", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/EnergyCubeTier;getMaxEnergy()J"))
    private long armory$energyCapacity(long original) {
        return this instanceof ArmoryStorage.StorageItem item ? item.storage().energyCapacity() : original;
    }
}
