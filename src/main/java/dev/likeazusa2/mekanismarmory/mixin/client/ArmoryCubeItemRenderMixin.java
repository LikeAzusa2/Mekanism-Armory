package dev.likeazusa2.mekanismarmory.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage;
import mekanism.api.tier.BaseTier;
import mekanism.client.model.ModelEnergyCore;
import mekanism.client.render.item.block.RenderEnergyCubeItem;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.FastColor;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = RenderEnergyCubeItem.class, remap = false)
abstract class ArmoryCubeItemRenderMixin {
    @WrapOperation(method = "renderByItem", at = @At(value = "INVOKE", target = "Lmekanism/client/model/ModelEnergyCore;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILmekanism/api/tier/BaseTier;F)V"))
    private void armory$itemCore(ModelEnergyCore model, PoseStack pose, MultiBufferSource buffers, int light, int overlay,
          BaseTier tier, float charge, Operation<Void> original, @Local(argsOnly = true) ItemStack stack) {
        if (stack.getItem() instanceof ArmoryStorage.StorageItem item) {
            int color = FastColor.ARGB32.color(FastColor.as8BitChannel(charge), item.storage().rank.color);
            model.renderToBuffer(pose, buffers.getBuffer(model.RENDER_TYPE), light, overlay, color);
        } else {
            original.call(model, pose, buffers, light, overlay, tier, charge);
        }
    }
}
