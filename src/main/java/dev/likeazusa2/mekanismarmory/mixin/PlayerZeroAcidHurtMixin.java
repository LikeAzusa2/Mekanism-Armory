package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.gun.GunDamage;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Restores the sentinel of a corrosion-only acid hit to exactly {@code 0.0F} at the entry of the native
 * {@code LivingEntity#hurt}, before any damage container or event exists.
 *
 * <h2>Why this stage</h2>
 * <p>The pinned {@code Player#hurt} ends with {@code p_36155_ == 0.0F ? false : super.hurt(...)} (see the runtime evidence
 * {@code .codex/task-runs/meka_rifle/client/api/Player.java} lines 889-920). A corrosion-only acid shot of this mod is a real
 * <b>zero-damage</b> native hit: {@code GunProjectile#applyAcidHit} performs exactly one {@code LivingEntity#hurt(source, 0)}
 * and applies the corrosion only when that hit was accepted. For a survival player the native guard therefore rejects the
 * zero hit before the native pipeline runs, so the corrosion of an unprotected survival player was never applied - the actual
 * production bug.
 *
 * <p>{@link GunDamage#hurt} passes {@link GunDamage#ZERO_ACID_SENTINEL} - a tiny positive amount that only exists to pass the
 * earlier {@code Player} guard - together with a running {@code ZeroAcidHit} marker of this thread. This wrapper asks
 * {@link GunDamage#zeroAcidAmount} for the amount the native method must really run with. For the exact sentinel of a matching
 * running zero-damage player acid hit it is {@code 0.0F}; for every other amount, target and source it is the argument
 * unchanged. The original method is then called <b>exactly once</b> with that amount, so the damage container is created with
 * {@code 0.0F}, the incoming damage event, the shield stage and the hurt interval all see {@code 0.0F}, and no health damage is
 * ever dealt.
 *
 * <h2>What stays native</h2>
 * <p>Nothing is cancelled and no state is written here. Because the value is reset before the container is pushed, every native
 * check of {@code LivingEntity#hurt} runs on the real zero amount: {@code isInvulnerableTo}, the client side, death, the
 * incoming damage event and its cancellation, the facing shield stage (which is skipped for {@code p_21017_ <= 0}, exactly as
 * the zero-damage acid path already expects and pre-checks with {@code isDamageSourceBlocked}), the invulnerability window and
 * the hurt interval. The earlier {@code Player} checks (invulnerable abilities, death, shoulder entities, difficulty scaling)
 * already ran natively in {@code Player#hurt} before it delegated here. So PvP, spawn protection, creative, shield, incoming
 * hooks/cancellation and the invulnerability frame are all honoured exactly as for any other hit.
 *
 * <p>This class lives in the dedicated {@code dev.likeazusa2.mekanismarmory.mixin} package, because the fixed Sponge Mixin
 * {@code MixinProcessor#applyMixins} rejects any class that is loaded directly and lies in the configured mixin package without
 * being a mixin. The shared {@code mekanismarmory.mixins.json} lists this class by its simple name in the common mixins array.
 *
 * <p>It composes with {@code TemporalHurtScopeCombat}, which wraps the same method: both wrappers run, and whichever order they
 * nest in, the amount handed to the real method is {@code 0.0F} for the matching sentinel (this wrapper either resets it before
 * delegating down, or resets the value it received from the outer wrapper). No other hit is affected.
 */
@Mixin(LivingEntity.class)
public abstract class PlayerZeroAcidHurtMixin {

    @WrapMethod(method = "hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z")
    private boolean mekanismarmory$zeroAcidAmount(DamageSource source, float amount, Operation<Boolean> original) {
        LivingEntity self = (LivingEntity) (Object) this;
        //Reset the sentinel of a running zero-damage player acid hit to 0.0F before any container or event; every other
        //amount/target/source keeps its value, so no unrelated hit is touched
        float realAmount = GunDamage.zeroAcidAmount(self, source, amount);
        //One original call, with either the restored 0.0F or the untouched amount, so every native step runs exactly once
        return original.call(source, realAmount);
    }
}
