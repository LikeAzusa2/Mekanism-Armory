package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/**
 * Marks the health write of the native damage path.
 *
 * <p>{@code actuallyHurt} is the native owner of armour, enchantment and absorption reduction and it ends with one
 * {@code setHealth(getHealth() - damage)} call. That call is a damage application, not a direct write: the Omega saving layers
 * already ran on the incoming amount, so the write must never apply phase isolation a second time. The marker set here lets the
 * health-write handler tell that write apart from a direct {@code setHealth} made by another system. The entity-scoped marker
 * surrounds only this exact invocation, not the rest of {@code actuallyHurt} or health writes on another entity.
 *
 * <p>Both native overrides need the marker: {@link LivingEntity#actuallyHurt} is used by every living entity and
 * {@link Player#actuallyHurt} overrides it for players. The original call is executed exactly once and its result is untouched.
 */
@Mixin(value = {LivingEntity.class, Player.class}, remap = false)
public abstract class OmegaNativeHurtWriteMixin {

    @WrapOperation(method = "actuallyHurt(Lnet/minecraft/world/damagesource/DamageSource;F)V", at = {
          @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setHealth(F)V"),
          @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setHealth(F)V")
    })
    private void mekanismarmory$markNativeHurtWrite(@Coerce LivingEntity entity, float health, Operation<Void> original) {
        OmegaDefense.enterNativeHurtWrite(entity);
        try {
            original.call(entity, health);
        } finally {
            OmegaDefense.exitNativeHurtWrite();
        }
    }
}
