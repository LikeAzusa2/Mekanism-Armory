package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.combat.QuantumExecutionDeathLogic;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SyncedDataHolder;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Synchronized health slot guard of the Quantum Judgment Unit.
 *
 * <p>Both {@code SynchedEntityData#set} overloads end in the three argument form, so this single injection covers every direct
 * write of the native health slot. A write of exactly that accessor on the server, for an entity whose health is owned by the
 * running attempt or by its bounded confirmed follow-up window, is refused; zero writes are let through because they are the
 * verdict itself, and so is every write on the client, whose synchronized data is never part of a server scope.
 *
 * <p>No other accessor, entity or value is touched, and the write is only dropped - it is never rewritten to a different
 * value, which would make the guard a hidden health mutation.
 */
@Mixin(value = SynchedEntityData.class, remap = false)
public abstract class QuantumExecutionDataHealthMixin {

    @Shadow
    @Final
    private SyncedDataHolder entity;

    /**
     * Refuses a direct write of the health slot owned by a running or just confirmed verdict.
     *
     * @param accessor accessor of the written value
     * @param value    written value
     * @param force    whether the write is forced
     * @param ci       callback of the injection
     */
    @Inject(method = "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V", at = @At("HEAD"),
          cancellable = true)
    private <T> void mekanismarmory$rejectQuantumHealthDataWrite(EntityDataAccessor<T> accessor, T value, boolean force,
          CallbackInfo ci) {
        if (!(entity instanceof LivingEntity living) || !(value instanceof Float health)) {
            return;
        }
        if (accessor != QuantumExecutionHealthAccessor.getHealthDataAccessor()) {
            return;
        }
        if (!QuantumExecutionDeathLogic.allowsHealthWrite(living, health)) {
            ci.cancel();
        }
    }
}
