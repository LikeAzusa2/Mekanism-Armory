package dev.likeazusa2.mekanismarmory.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.quantum.QuantumFragments;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips the native world model of a cut entity only while its captured fragments are being drawn.
 *
 * <p>This hook is limited to {@link LevelRenderer}'s private world entity pass, so entity previews, the
 * inventory and the held-item (first person) renderer are untouched. It never hides an entity by id alone:
 * the fragment store validates instance identity, UUID and its current world epoch before returning
 * {@code true}, and it only does so after a real mesh split succeeded.</p>
 */
@Mixin(LevelRenderer.class)
abstract class QuantumWorldEntityMixin {
    @Inject(method = "renderEntity", at = @At("HEAD"), cancellable = true)
    private void mekanismarmory$replaceQuantumCutEntity(Entity entity, double cameraX, double cameraY,
                                                        double cameraZ, float partialTick, PoseStack pose,
                                                        MultiBufferSource buffers, CallbackInfo callback) {
        if (entity instanceof LivingEntity living && QuantumFragments.replaceWorldModel(living, partialTick)) {
            callback.cancel();
        }
    }
}
