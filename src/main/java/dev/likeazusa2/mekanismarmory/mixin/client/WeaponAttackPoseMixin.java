package dev.likeazusa2.mekanismarmory.mixin.client;

import dev.likeazusa2.mekanismarmory.client.weapon.WeaponClientDispatch;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Firearms supply their own actions; vanilla melee twisting must not move their shoulder anchors. */
@Mixin(HumanoidModel.class)
public abstract class WeaponAttackPoseMixin {
    @Inject(method = "setupAttackAnimation", at = @At("HEAD"), cancellable = true)
    private void mekanismarmory$skipFirearmSwing(LivingEntity entity, float ageInTicks, CallbackInfo ci) {
        if ((Object) this instanceof PlayerModel<?> && entity instanceof AbstractClientPlayer player
              && player.isAlive() && !player.isSpectator() && WeaponClientDispatch.handlesAttack(player.getMainHandItem())) {
            ci.cancel();
        }
    }
}
