package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.combat.QuantumExecutionDeathLogic;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Health setter guard of the Quantum Judgment Unit.
 *
 * <p>While the exact attempt of {@link QuantumExecutionDeathLogic} owns the lethal health of its target, and during the one
 * bounded follow-up server tick of its confirmed instance, a native refill of that very health slot is refused. Everything
 * else - zero writes, other entities, the client side, every write outside the scope - passes through unchanged, so the guard
 * can never freeze a health value a legitimate handler of the same death wants to write.
 *
 * <p>The synchronized health data of the same slot is guarded separately, because a direct
 * {@code SynchedEntityData#set} does not run through this setter.
 */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class QuantumExecutionHealthMixin {

    /**
     * Refuses a refill of the health slot owned by a running or just confirmed verdict.
     *
     * @param requestedHealth health the write asked for
     * @param ci              callback of the injection
     */
    @Inject(method = "setHealth", at = @At("HEAD"), cancellable = true)
    private void mekanismarmory$rejectQuantumRefill(float requestedHealth, CallbackInfo ci) {
        if (!QuantumExecutionDeathLogic.allowsHealthWrite((LivingEntity) (Object) this, requestedHealth)) {
            ci.cancel();
        }
    }
}
