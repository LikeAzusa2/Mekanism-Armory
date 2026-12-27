package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.factory.*;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Pseudo
@Mixin(targets={"com.jerry.mekaf.common.tile.factory.base.TileEntityAdvancedFactoryBase",
      "com.jerry.mekaf.common.tile.factory.base.TileEntityChemicalToChemicalFactory",
      "com.jerry.mekaf.common.tile.factory.base.TileEntityChemicalToItemFactory",
      "com.jerry.mekaf.common.tile.factory.base.TileEntityItemToChemicalFactory",
      "com.jerry.mekaf.common.tile.factory.base.TileEntityItemToItemAdvancedFactory",
      "com.jerry.mekaf.common.tile.factory.TileEntityDissolvingFactory",
      "com.jerry.mekaf.common.tile.factory.TileEntityLiquifyingFactory",
      "com.jerry.mekaf.common.tile.factory.TileEntityPaintingFactory",
      "com.jerry.mekaf.common.tile.factory.TileEntityPressurizedReactingFactory",
      "com.jerry.mekaf.common.tile.factory.TileEntityWashingFactory",
      "com.jerry.mekmm.common.tile.factory.TileEntityMoreMachineFactory",
      "com.jerry.mekmm.common.tile.factory.TileEntityMoreMachineItemToItemFactory",
      "com.jerry.mekmm.common.tile.factory.TileEntityPlantingFactory",
      "com.jerry.mekmm.common.tile.factory.TileEntityRecyclingFactory",
      "com.jerry.mekmm.common.tile.factory.TileEntityReplicatingFactory"},remap=false)
abstract class MoreLanesMixin {
    @Unique private FactoryExtension armory$spec() {
        return FactoryExtension.of(((TileEntityConfigurableMachine)(Object)this).getBlockHolder().value());
    }
    @ModifyExpressionValue(method={"<init>","presetVariables","loadAdditional","addSlots","addTanks","getInitialFluidTanks",
          "getInitialChemicalTanks","sortInventoryOrTank","distributeChemicals"},
          at=@At(value="FIELD",target="Lmekanism/common/tier/FactoryTier;processes:I"),require=1)
    private int armory$lanes(int n) {
        var spec=armory$spec();
        return spec==null?n:spec.rank().lanes;
    }

    @ModifyConstant(method={"addTanks","getInitialChemicalTanks","distributeChemicals"},
          constant={@Constant(longValue=10000L),@Constant(longValue=210L)},require=0)
    private long armory$chemicalCapacity(long n) {
        var spec=armory$spec();
        return spec==null?n:n*FactoryStacking.scale(spec.rank());
    }

    @ModifyConstant(method="getInitialFluidTanks",constant=@Constant(intValue=10000),require=0)
    private int armory$fluidCapacity(int n) {
        var spec=armory$spec();
        if(spec==null)return n;
        int scale=FactoryStacking.scale(spec.rank());
        // The washer already multiplies capacity by the process count twice.
        if(spec.instant())scale=Math.max(1,scale/spec.rank().lanes);
        return n*scale;
    }

    @ModifyExpressionValue(method={"distributeItems"},at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;getMaxStackSize()I"),require=0)
    private int armory$sortLimit(int n) {
        var spec=armory$spec();
        return spec==null?n:FactoryStacking.limit(n,FactoryStacking.capacity(spec.rank()));
    }
}
