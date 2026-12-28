package dev.likeazusa2.mekanismarmory.common.storage;

import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.common.recipe.WrappedShapedRecipe;
import mekanism.common.util.StorageUtils;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;

/** Keep the center's components (including bin lock and side config), plus both tablets' charge. */
public final class StorageUpgradeRecipe extends WrappedShapedRecipe {
    public StorageUpgradeRecipe(ShapedRecipe recipe) {
        super(recipe);
        if (getWidth() != 3 || getHeight() != 3 || recipe.getResultItem(null).getCount() != 1
              || !(recipe.getResultItem(null).getItem() instanceof ArmoryStorage.StorageItem)) {
            throw new IllegalArgumentException("Expected a 3x3 recipe for one Armory cube or bin");
        }
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        if (input.width() != 3 || input.height() != 3) return ItemStack.EMPTY;
        ItemStack center = input.getItem(4);
        if (!(center.getItem() instanceof BlockItem source)) return ItemStack.EMPTY;
        var result = getResultItem(provider);
        var storage = ((ArmoryStorage.StorageItem) result.getItem()).storage();
        var target = storage.upgrade(source.getBlock());
        if (target == null || !result.is(target.asItem())) return ItemStack.EMPTY;
        var upgraded = center.transmuteCopy(target.asItem(), 1);
        if (target == storage.cube) {
            var energy = StorageUtils.getEnergyContainer(upgraded, 0);
            if (energy == null) return ItemStack.EMPTY;
            for (int i = 1; i <= 7; i += 6) {
                var tablet = StorageUtils.getEnergyContainer(input.getItem(i), 0);
                if (tablet != null && energy.insert(tablet.getEnergy(), Action.EXECUTE, AutomationType.MANUAL) != 0) {
                    return ItemStack.EMPTY;
                }
            }
        }
        return upgraded;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ArmoryStorage.UPGRADE.get();
    }
}
