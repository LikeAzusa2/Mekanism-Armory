package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaAttributeOwner;
import dev.likeazusa2.mekanismarmory.common.omega.defense.PhaseMaxHealthGuard;
import java.lang.ref.WeakReference;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Lazy owner binding on the exact MAX_HEALTH instance, including replacement of that map entry. */
@Mixin(value = AttributeMap.class, remap = false)
public abstract class OmegaAttributeMapMixin implements OmegaAttributeOwner {
    @Unique private WeakReference<LivingEntity> armory$attributeOwner;

    @Override public void armory$bindAttributeOwner(LivingEntity owner) {
        armory$attributeOwner = new WeakReference<>(owner);
    }

    @Inject(method = "getInstance", at = @At("RETURN"))
    private void armory$bindMaximum(Holder<Attribute> attribute, CallbackInfoReturnable<AttributeInstance> cir) {
        if (attribute.is(Attributes.MAX_HEALTH) && armory$attributeOwner != null) {
            LivingEntity owner = armory$attributeOwner.get();
            if (owner != null && cir.getReturnValue() != null) PhaseMaxHealthGuard.observe(owner, cir.getReturnValue());
        }
    }

    @Inject(method = "getValue", at = @At("HEAD"))
    private void armory$bindBeforeValue(Holder<Attribute> attribute, CallbackInfoReturnable<Double> cir) {
        if (attribute.is(Attributes.MAX_HEALTH) && armory$attributeOwner != null) {
            LivingEntity owner = armory$attributeOwner.get();
            if (owner != null) ((AttributeMap) (Object) this).getInstance(attribute);
        }
    }
}
