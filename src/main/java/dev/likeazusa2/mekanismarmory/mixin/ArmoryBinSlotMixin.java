package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage;
import mekanism.common.attachments.containers.item.ComponentBackedBinInventorySlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ComponentBackedBinInventorySlot.class, remap = false)
abstract class ArmoryBinSlotMixin {
    @ModifyExpressionValue(method = "<init>", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/BinTier;getStorage()I"))
    private static int armory$binCapacity(int original, net.minecraft.world.item.ItemStack stack) {
        return stack.getItem() instanceof ArmoryStorage.StorageItem item ? item.storage().binCapacity() : original;
    }
}
