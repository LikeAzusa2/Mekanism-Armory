package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets={"com.jerry.mekaf.common.tile.factory.base.TileEntityChemicalToChemicalFactory",
      "com.jerry.mekaf.common.tile.factory.base.TileEntityItemToChemicalFactory",
      "com.jerry.mekaf.common.tile.factory.base.TileEntityChemicalToItemFactory"},remap=false)
abstract class MoreTankSortingMixin {
    @Inject(method="sortInventoryOrTank",at=@At("HEAD"),cancellable=true)
    private void armory$groupInsteadOfSplitting(CallbackInfo ci) {
        var control=FactoryControl.get((TileEntityConfigurableMachine)(Object)this);
        if(control!=null && control.grouping!=null) {
            control.grouping.invalidate();
            ci.cancel();
        } else if(control!=null && control.extension.chemicals()==1) {
            dev.likeazusa2.mekanismarmory.common.factory.FactoryTankGrouping.compactProducts(control);
        }
    }
}
