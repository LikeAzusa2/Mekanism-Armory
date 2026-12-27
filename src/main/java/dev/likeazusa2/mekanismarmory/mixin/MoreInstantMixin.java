package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.likeazusa2.mekanismarmory.common.factory.*;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Pseudo
@Mixin(targets={"com.jerry.mekaf.common.tile.factory.TileEntityWashingFactory",
      "com.jerry.mekaf.common.tile.factory.TileEntityCentrifugingFactory"},remap=false)
abstract class MoreInstantMixin {
    @ModifyReturnValue(method="lambda$createNewCachedRecipe$4",at=@At("RETURN"))
    private int armory$limit(int speed) {
        var control=FactoryControl.get((TileEntityConfigurableMachine)(Object)this);
        return control==null?speed:control.operations(speed);
    }
}
