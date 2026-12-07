package dev.likeazusa2.mekanismarmory.mixin.client;

import dev.likeazusa2.mekanismarmory.client.quantum.QuantumSlashRenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Poses the arms of a player that has an accepted Quantum Judgment action.
 *
 * <p>The injection targets the tail of {@code setupAnim}, so the vanilla arm and sleeve values are
 * always computed first and every other player model, every inventory preview and the next frame
 * keep the untouched vanilla pose.</p>
 */
@Mixin(PlayerModel.class)
public abstract class QuantumPlayerModelMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void mekanismarmory$poseQuantumArms(LivingEntity entity, float limbSwing, float limbSwingAmount,
                                                float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
        if (entity instanceof AbstractClientPlayer player) {
            QuantumSlashRenderer.posePlayerModel((PlayerModel<?>) (Object) this, player);
        }
    }
}
