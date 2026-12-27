package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.factory.*;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import mekanism.api.recipes.SawmillRecipe.ChanceOutput;
import mekanism.api.recipes.outputs.IOutputHandler;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets={"com.jerry.mekmm.common.tile.factory.TileEntityPlantingFactory"},remap=false)
abstract class MorePlantingMixin {
    @Shadow(remap=false) private IOutputHandler<ChanceOutput>[] outputHandlers;
    @Inject(method="<init>",at=@At("RETURN"))
    private void armory$aggregate(CallbackInfo ci) {
        var ctrl=FactoryControl.get((TileEntityConfigurableMachine)(Object)this);
        if(ctrl!=null)AlloySawingFactory.aggregate(outputHandlers,ctrl.outputs);
    }
}
