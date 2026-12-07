package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.PhaseMaxHealthGuard;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Native MAX_HEALTH mutation transactions and validation of an already bound instance before getValue.
 * Nested mutators share one snapshot and one payment. Native lifecycle scopes are explicitly free.
 */
@Mixin(value = AttributeInstance.class, remap = false)
public abstract class OmegaMaxHealthGuardMixin {
    @Inject(method = "getValue", at = @At("HEAD"))
    private void armory$validateBoundMaximum(CallbackInfoReturnable<Double> cir) {
        PhaseMaxHealthGuard.observe((AttributeInstance) (Object) this);
    }

    @WrapMethod(method = "setBaseValue(D)V")
    private void mekanismarmory$wrapSetBaseValue(double value, Operation<Void> original) {
        mekanismarmory$mutate(original, value);
    }

    @WrapMethod(method = "addTransientModifier(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier;)V")
    private void mekanismarmory$wrapAddTransientModifier(AttributeModifier modifier, Operation<Void> original) {
        mekanismarmory$mutate(original, modifier);
    }

    @WrapMethod(method = "addOrUpdateTransientModifier(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier;)V")
    private void mekanismarmory$wrapAddOrUpdateTransientModifier(AttributeModifier modifier, Operation<Void> original) {
        mekanismarmory$mutate(original, modifier);
    }

    @WrapMethod(method = "addPermanentModifier(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier;)V")
    private void mekanismarmory$wrapAddPermanentModifier(AttributeModifier modifier, Operation<Void> original) {
        mekanismarmory$mutate(original, modifier);
    }

    @WrapMethod(method = "addOrReplacePermanentModifier(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier;)V")
    private void mekanismarmory$wrapAddOrReplacePermanentModifier(AttributeModifier modifier, Operation<Void> original) {
        //The native method removes the old modifier and then adds the new one; both are nested transactions of the same snapshot
        mekanismarmory$mutate(original, modifier);
    }

    @WrapMethod(method = "removeModifier(Lnet/minecraft/resources/ResourceLocation;)Z")
    private boolean mekanismarmory$wrapRemoveModifier(ResourceLocation id, Operation<Boolean> original) {
        PhaseMaxHealthGuard.Mutation mutation = PhaseMaxHealthGuard.beginMutation((AttributeInstance) (Object) this);
        boolean completed = false;
        try {
            boolean removed = original.call(id);
            completed = true;
            return removed;
        } finally {
            PhaseMaxHealthGuard.endMutation(mutation, completed);
        }
    }

    @WrapMethod(method = "removeModifier(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier;)V")
    private void mekanismarmory$wrapRemoveModifierInstance(AttributeModifier modifier, Operation<Void> original) {
        mekanismarmory$mutate(original, modifier);
    }

    @WrapMethod(method = "removeModifiers()V")
    private void mekanismarmory$wrapRemoveModifiers(Operation<Void> original) {
        //One transaction for the whole bulk removal, with the per-modifier nested calls joining it
        mekanismarmory$mutate(original);
    }

    @WrapMethod(method = "replaceFrom(Lnet/minecraft/world/entity/ai/attributes/AttributeInstance;)V")
    private void mekanismarmory$wrapReplaceFrom(AttributeInstance source, Operation<Void> original) {
        //The guard's own repair is marked, so beginMutation reports no transaction and this wrapper does nothing
        mekanismarmory$mutate(original, source);
    }

    /** Runs one hooked mutation inside its transaction, which is always closed even when the mutation throws. */
    @Unique
    private void mekanismarmory$mutate(Operation<?> original, Object... arguments) {
        PhaseMaxHealthGuard.Mutation mutation = PhaseMaxHealthGuard.beginMutation((AttributeInstance) (Object) this);
        boolean completed = false;
        try {
            original.call(arguments);
            completed = true;
        } finally {
            PhaseMaxHealthGuard.endMutation(mutation, completed);
        }
    }
}
