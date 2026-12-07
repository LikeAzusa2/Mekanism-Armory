package dev.likeazusa2.mekanismarmory.mixin.client;

import dev.likeazusa2.mekanismarmory.client.weapon.WeaponClientDispatch;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Restores weapon-owned arm scales before vanilla setup, then dispatches the held weapon's native arm pose. */
@Mixin(PlayerModel.class)
public abstract class MekaRiflePlayerModelMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("HEAD"))
    private void mekanismarmory$restoreWeaponArms(LivingEntity entity, float limbSwing, float limbSwingAmount,
          float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
        WeaponClientDispatch.beforePlayerPose((PlayerModel<?>) (Object) this);
    }

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void mekanismarmory$poseMekaRifleArms(LivingEntity entity, float limbSwing, float limbSwingAmount,
                                                  float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
        if (entity instanceof AbstractClientPlayer player) {
            WeaponClientDispatch.posePlayerModel((PlayerModel<?>) (Object) this, player);
        }
    }
}
