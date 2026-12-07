package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import org.spongepowered.asm.mixin.Mixin;

/** Loading health and normal attribute clamping are lifecycle writes, not direct damage. */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class OmegaHealthLifecycleMixin {
    @WrapMethod(method = "readAdditionalSaveData")
    private void armory$loadingHealth(CompoundTag tag, Operation<Void> original) {
        OmegaDefense.enterLifecycleWrite((LivingEntity) (Object) this);
        try { original.call(tag); } finally { OmegaDefense.exitLifecycleWrite(); }
    }

    @WrapMethod(method = "onAttributeUpdated")
    private void armory$attributeHealth(Holder<Attribute> attribute, Operation<Void> original) {
        OmegaDefense.enterLifecycleWrite((LivingEntity) (Object) this);
        try { original.call(attribute); } finally { OmegaDefense.exitLifecycleWrite(); }
    }
}
