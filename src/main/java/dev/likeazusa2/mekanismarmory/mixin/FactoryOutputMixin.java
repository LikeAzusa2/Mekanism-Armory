package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryStacking;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.inventory.IInventorySlot;
import mekanism.api.recipes.cache.CachedRecipe.OperationTracker;
import mekanism.common.inventory.slot.OutputInventorySlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import mekanism.api.recipes.outputs.OutputHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value=OutputHelper.class,remap=false)
abstract class FactoryOutputMixin {
    // A standard, empty output slot accepts up to its limit. Probe the actual recipe
    // stack instead of allocating a max-sized copy for every lane on every tick.
    @Inject(method="calculateOperationsCanSupport(Lmekanism/api/recipes/cache/CachedRecipe$OperationTracker;Lmekanism/api/recipes/cache/CachedRecipe$OperationTracker$RecipeError;Lmekanism/api/inventory/IInventorySlot;Lnet/minecraft/world/item/ItemStack;)V",
          at=@At("HEAD"),cancellable=true)
    private static void armory$emptyOutput(OperationTracker tracker,OperationTracker.RecipeError error,IInventorySlot slot,
          ItemStack product,CallbackInfo ci) {
        if(slot.getClass()!=OutputInventorySlot.class || !slot.isEmpty() || product.isEmpty()
              || !(slot instanceof FactoryStacking.Storage storage) || storage.armory$capacity()<=64
              || product.getMaxStackSize()!=64)return;
        int operations=slot.getLimit(product)/product.getCount();
        if(operations>0 && slot.insertItem(product,Action.SIMULATE,AutomationType.INTERNAL).isEmpty()) {
            tracker.updateOperations(operations);
            ci.cancel();
        }
    }

    @ModifyExpressionValue(method="calculateOperationsCanSupport(Lmekanism/api/recipes/cache/CachedRecipe$OperationTracker;Lmekanism/api/recipes/cache/CachedRecipe$OperationTracker$RecipeError;Lmekanism/api/inventory/IInventorySlot;Lnet/minecraft/world/item/ItemStack;)V",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;getMaxStackSize()I"))
    private static int armory$space(int normal,@Local(argsOnly=true) IInventorySlot slot) {
        return slot instanceof FactoryStacking.Storage storage ? FactoryStacking.limit(normal,storage.armory$capacity()) : normal;
    }
}
