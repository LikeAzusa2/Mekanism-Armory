package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaAttributeOwner;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaIntegrity;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaLivingAccess;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Scalar validation on actual native reads, not replacement values or a world-wide entity scan. */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class OmegaLivingIntegrityMixin implements OmegaLivingAccess {
    @Shadow protected boolean dead;
    @Shadow public int deathTime;
    @Unique private boolean armory$ready;
    @Unique private OmegaIntegrity.State armory$integrity;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void armory$constructed(CallbackInfo ci) { armory$ready = true; }

    @Inject(method = {"getHealth", "isAlive", "isDeadOrDying"}, at = @At("HEAD"))
    private void armory$validateContinuity(CallbackInfoReturnable<?> cir) {
        OmegaIntegrity.reconcile((LivingEntity) (Object) this);
    }

    @Inject(method = "getAttributes", at = @At("RETURN"))
    private void armory$ownNativeAttributes(CallbackInfoReturnable<AttributeMap> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (OmegaIntegrity.relevant(self)) ((OmegaAttributeOwner) cir.getReturnValue()).armory$bindAttributeOwner(self);
    }

    @Override public boolean armory$integrityReady() { return armory$ready; }
    @Override public OmegaIntegrity.State armory$integrityState() { return armory$integrity; }
    @Override public void armory$integrityState(OmegaIntegrity.State state) { armory$integrity = state; }
    @Override public boolean armory$rawDead() { return dead; }
    @Override public void armory$rawDead(boolean value) { dead = value; }
    @Override public int armory$rawDeathTime() { return deathTime; }
    @Override public void armory$rawDeathTime(int value) { deathTime = value; }
}
