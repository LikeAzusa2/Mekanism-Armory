package dev.likeazusa2.mekanismarmory.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.gun.RifleCorrosionRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Delegates the single original model/armor draw, before dispatcher fire, shadows, labels or debug effects. */
@Mixin(EntityRenderDispatcher.class)
abstract class RifleCorrosionRenderMixin {
    @WrapOperation(method = "render", at = @At(value = "INVOKE",
          target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;render(Lnet/minecraft/world/entity/Entity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V"))
    private <E extends Entity> void armory$liveCorrosion(EntityRenderer<E> renderer, E entity, float yaw,
          float partial, PoseStack pose, MultiBufferSource buffers, int light, Operation<Void> original) {
        RifleCorrosionRenderer.Capture capture = RifleCorrosionRenderer.begin(entity, buffers);
        original.call(renderer, entity, yaw, partial, pose, capture == null ? buffers : capture, light);
        if (capture != null) capture.finish();
    }
}
