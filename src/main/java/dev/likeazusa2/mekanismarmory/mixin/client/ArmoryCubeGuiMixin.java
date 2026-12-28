package dev.likeazusa2.mekanismarmory.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage;
import mekanism.client.gui.GuiEnergyCube;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = GuiEnergyCube.class, remap = false)
abstract class ArmoryCubeGuiMixin {
    @ModifyExpressionValue(method = "lambda$addGuiElements$0", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/EnergyCubeTier;getOutput()J"))
    private long armory$output(long original) {
        var storage = ArmoryStorage.of(((GuiEnergyCube) (Object) this).getTileEntity().getBlockState().getBlock());
        return storage == null ? original : storage.output();
    }
}
