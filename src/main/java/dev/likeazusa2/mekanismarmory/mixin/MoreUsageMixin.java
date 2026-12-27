package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.factory.*;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import mekanism.api.recipes.cache.ItemStackConstantChemicalToObjectCachedRecipe.ChemicalUsageMultiplier;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets={"com.jerry.mekaf.common.tile.factory.TileEntityPaintingFactory",
      "com.jerry.mekmm.common.tile.factory.TileEntityPlantingFactory"},remap=false)
abstract class MoreUsageMixin {
    @Shadow(remap=false) @Mutable @Final private ChemicalUsageMultiplier chemicalUsageMultiplier;
    @Inject(method="<init>",at=@At("RETURN"))
    private void armory$usage(CallbackInfo ci) {
        var ctrl=FactoryControl.get((TileEntityConfigurableMachine)(Object)this);
        if(ctrl==null)return;
        var original=chemicalUsageMultiplier;
        chemicalUsageMultiplier=(used,ticks)->original.getToUse(used/Math.max(1,ctrl.operations(1)),ticks);
    }
}
