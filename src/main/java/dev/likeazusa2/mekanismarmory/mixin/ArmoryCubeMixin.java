package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage;
import mekanism.common.tile.TileEntityEnergyCube;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = TileEntityEnergyCube.class, remap = false)
abstract class ArmoryCubeMixin {
    @ModifyExpressionValue(method = "lambda$new$0", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/EnergyCubeTier;getOutput()J"))
    private long armory$output(long original) {
        var storage = ArmoryStorage.of(((TileEntityEnergyCube) (Object) this).getBlockState().getBlock());
        return storage == null ? original : storage.output();
    }
}
