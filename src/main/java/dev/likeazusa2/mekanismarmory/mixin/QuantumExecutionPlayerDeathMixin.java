package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.combat.QuantumExecutionDeathLogic;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Player side of the native death scope of the Quantum Judgment Unit.
 *
 * <p>{@code ServerPlayer#die} carries its own {@code CommonHooks.onLivingDeath} expression and its own confirmation point: it
 * ends by storing the last death location instead of the pose of {@code LivingEntity#die}. Both are handled here with the same
 * identity scoping as {@link QuantumExecutionDeathMixin}: the cancelled result of the event bus is overridden only for the
 * exact attempt of this very player instance and this very damage source instance, the attacker credit is recorded before the
 * body reads it, and the death is confirmed exactly when the native method stored the death location. A listener that cancels
 * the death of another player is still honoured. Nullpoint's HONOR_VETO policy also retains the original cancelled flag.
 *
 * <p>Nothing here touches the health of the player, its inventory or its respawn flow.
 */
@Mixin(value = ServerPlayer.class, remap = false)
public abstract class QuantumExecutionPlayerDeathMixin {

    /**
     * Overrides the cancelled result of the player death event for exactly one scoped attempt and records the attacker credit.
     *
     * @param canceled the unmodified result of the native death event dispatch
     * @param source   damage source of this death
     *
     * @return the effective cancelled flag of this death
     */
    @ModifyExpressionValue(method = "die", at = @At(value = "INVOKE",
          target = "Lnet/neoforged/neoforge/common/CommonHooks;onLivingDeath(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean mekanismarmory$scopeQuantumPlayerDeath(boolean canceled, DamageSource source) {
        ServerPlayer self = (ServerPlayer) (Object) this;
        boolean scoped = QuantumExecutionDeathLogic.overridesDeathVeto(self, source);
        if (scoped) {
            canceled = false;
        }
        if (!canceled) {
            QuantumExecutionDeathLogic.recordDeathCredit(self, source);
        }
        return canceled;
    }

    /**
     * Marks the exact scoped attempt of this player instance as confirmed once the native death stored the death location.
     *
     * @param source damage source of this death
     * @param ci     callback of the injection
     */
    @Inject(method = "die", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
          target = "Lnet/minecraft/server/level/ServerPlayer;setLastDeathLocation(Ljava/util/Optional;)V"))
    private void mekanismarmory$confirmQuantumPlayerDeath(DamageSource source, CallbackInfo ci) {
        QuantumExecutionDeathLogic.confirmDeath((ServerPlayer) (Object) this, source);
    }
}
