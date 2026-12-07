package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorInterop;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaItems;
import java.util.LinkedHashSet;
import java.util.Set;
import mekanism.api.gear.ModuleData;
import mekanism.common.content.gear.ModuleHelper;
import net.minecraft.core.Holder;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ModuleHelper.class, remap = false)
public abstract class OmegaModuleInteropMixin {
    @Inject(method = "getSupported", at = @At("RETURN"), cancellable = true)
    private void armory$omegaSupported(Item item, CallbackInfoReturnable<Set<ModuleData<?>>> cir) {
        Item nativeItem = OmegaArmorInterop.vanillaEquivalent(item);
        if (nativeItem != null) {
            Set<ModuleData<?>> merged = new LinkedHashSet<>(cir.getReturnValue());
            merged.addAll(ModuleHelper.get().getSupported(nativeItem));
            cir.setReturnValue(Set.copyOf(merged));
        }
    }

    @Inject(method = "getSupportedItems", at = @At("RETURN"), cancellable = true)
    private void armory$omegaSupportedItems(Holder<ModuleData<?>> module, CallbackInfoReturnable<Set<Item>> cir) {
        Set<Item> supported = cir.getReturnValue();
        Set<Item> merged = null;
        for (var armor : ArmoryOmegaItems.ARMOR) {
            if (supported.contains(OmegaArmorInterop.vanillaEquivalent(armor.get()))) {
                if (merged == null) {
                    merged = new LinkedHashSet<>(supported);
                }
                merged.add(armor.get());
            }
        }
        if (merged != null) {
            cir.setReturnValue(Set.copyOf(merged));
        }
    }
}
