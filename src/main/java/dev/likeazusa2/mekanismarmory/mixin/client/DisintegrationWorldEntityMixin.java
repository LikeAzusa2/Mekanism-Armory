package dev.likeazusa2.mekanismarmory.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** World-only takeover: GUI previews/first-person rendering never consult this marker. */
@Mixin(LevelRenderer.class)
abstract class DisintegrationWorldEntityMixin {
    @Inject(method = "renderEntity(Lnet/minecraft/world/entity/Entity;DDDFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), cancellable = true)
    private void mekanismarmory$replaceDissolvedEntity(Entity entity, double x, double y, double z, float partial,
                                                       PoseStack pose, MultiBufferSource buffers, CallbackInfo callback) {
        if (entity instanceof LivingEntity living && DisintegrationRenderer.hides(living)) callback.cancel();
    }
}
