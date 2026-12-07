package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Attack frame of one native {@code hurt} call.
 *
 * <p>The frame is opened before the original method and closed in a {@code finally} block, so it encloses the <b>whole</b>
 * native hit: the incoming-damage event, the shield block, the armour/magic/absorption reductions, the final health write, the
 * death and the effects that follow. The frame owns the exact source, the exact positive pre-hit health and the single paid flag
 * of that attack, so:
 * <ul>
 *     <li>the health write, the death and the removal of this one invocation share one anchor charge,</li>
 *     <li>two independent hits of the same tick are two frames and are charged twice, even when they reuse the very same
 *     {@link DamageSource} object,</li>
 *     <li>a direct operation outside every hit owns its own one-shot transaction and never reuses this frame's health.</li>
 * </ul>
 *
 * <p>The original method is called exactly once, unmodified, and its boolean result is returned untouched: every native branch,
 * event, reduction, totem, absorption and death path of the hit still runs exactly once. Nothing here cancels a hit or changes a
 * damage, health, armour or energy value.
 */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class OmegaHurtContextMixin {

    @WrapMethod(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z")
    private boolean mekanismarmory$wrapHurtFrame(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity self = (LivingEntity) (Object) this;
        OmegaDefense.HitScope scope = OmegaDefense.openNativeHit(self, source);
        try {
            return original.call(source, amount);
        } finally {
            scope.close();
        }
    }
}
