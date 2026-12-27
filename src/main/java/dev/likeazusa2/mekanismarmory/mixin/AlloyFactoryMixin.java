package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.AlloyBlock;
import mekanism.common.tile.factory.TileEntityFactory;
import mekanism.common.tile.factory.TileEntityItemStackChemicalToItemStackFactory;
import mekanism.common.tile.factory.TileEntityItemToItemFactory;
import mekanism.common.tile.factory.TileEntitySawingFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Only redirect capacity reads while creating/loading a factory. No global tier edits or tick-time lookups. */
@Mixin(value = {TileEntityFactory.class, TileEntityItemToItemFactory.class, TileEntitySawingFactory.class,
      TileEntityItemStackChemicalToItemStackFactory.class}, remap = false)
abstract class AlloyFactoryMixin {
    @ModifyExpressionValue(method = {"<init>", "presetVariables", "loadAdditional", "addSlots", "getInitialChemicalTanks"},
          at = @At(value = "FIELD", target = "Lmekanism/common/tier/FactoryTier;processes:I"), require = 4)
    private int armory$factoryLanes(int original) {
        TileEntityFactory<?> factory = (TileEntityFactory<?>) (Object) this;
        return factory.getBlockHolder().value() instanceof AlloyBlock block ? block.rank.lanes : original;
    }
}
