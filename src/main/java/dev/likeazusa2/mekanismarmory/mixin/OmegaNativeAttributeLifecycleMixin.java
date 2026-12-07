package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.PhaseMaxHealthGuard;
import java.util.Map;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

/** Only native equipment recomputation and native effect callbacks own a free attribute lifecycle scope. */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class OmegaNativeAttributeLifecycleMixin {
    @WrapMethod(method = "collectEquipmentChanges")
    private Map<EquipmentSlot, ItemStack> armory$nativeEquipment(Operation<Map<EquipmentSlot, ItemStack>> original) {
        LivingEntity wearer = (LivingEntity) (Object) this;
        PhaseMaxHealthGuard.enterNativeChange(wearer);
        try { return original.call(); } finally { PhaseMaxHealthGuard.exitNativeChange(wearer); }
    }

    @WrapMethod(method = "onEffectAdded")
    private void armory$nativeEffectAdded(MobEffectInstance effect, Entity source, Operation<Void> original) {
        LivingEntity wearer = (LivingEntity) (Object) this;
        PhaseMaxHealthGuard.enterNativeChange(wearer);
        try { original.call(effect, source); } finally { PhaseMaxHealthGuard.exitNativeChange(wearer); }
    }

    @WrapMethod(method = "onEffectUpdated")
    private void armory$nativeEffectUpdated(MobEffectInstance effect, boolean attributes, Entity source, Operation<Void> original) {
        LivingEntity wearer = (LivingEntity) (Object) this;
        PhaseMaxHealthGuard.enterNativeChange(wearer);
        try { original.call(effect, attributes, source); } finally { PhaseMaxHealthGuard.exitNativeChange(wearer); }
    }

    @WrapMethod(method = "onEffectRemoved")
    private void armory$nativeEffectRemoved(MobEffectInstance effect, Operation<Void> original) {
        LivingEntity wearer = (LivingEntity) (Object) this;
        PhaseMaxHealthGuard.enterNativeChange(wearer);
        try { original.call(effect); } finally { PhaseMaxHealthGuard.exitNativeChange(wearer); }
    }
}
