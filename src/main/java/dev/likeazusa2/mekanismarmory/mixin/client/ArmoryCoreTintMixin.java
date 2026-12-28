package dev.likeazusa2.mekanismarmory.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.client.machine.StorageClient;
import mekanism.client.model.ModelEnergyCore;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ModelEnergyCore.class, remap = false)
abstract class ArmoryCoreTintMixin implements StorageClient.CoreTint {
    @Unique private int armory$tint;

    @Override
    public void armory$setTint(int rgb) {
        armory$tint = rgb;
    }

    @ModifyExpressionValue(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;IILmekanism/api/SupportsColorMap;F)V", at = @At(value = "INVOKE", target = "Lmekanism/api/SupportsColorMap;getPackedColor(I)I"))
    private int armory$tintCore(int original) {
        return armory$tint == 0 ? original : (original & 0xFF000000) | armory$tint;
    }
}
