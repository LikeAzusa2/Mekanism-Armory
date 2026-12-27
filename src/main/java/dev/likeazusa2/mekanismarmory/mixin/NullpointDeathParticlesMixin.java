package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.sniper.NullpointImpact;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suppress just the death puff for every observer, including late trackers. Keep native removal. */
@Mixin(ServerLevel.class)
public abstract class NullpointDeathParticlesMixin {
    @Inject(method = "broadcastEntityEvent", at = @At("HEAD"), cancellable = true)
    private void armory$skipNullpointPoof(Entity entity, byte event, CallbackInfo ci) {
        if (event == EntityEvent.POOF && entity instanceof LivingEntity target && NullpointImpact.disintegrating(target)) {
            ci.cancel();
        }
    }
}
