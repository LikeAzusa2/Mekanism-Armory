package dev.likeazusa2.mekanismarmory.common.tank;

import mekanism.common.recipe.WrappedShapedRecipe;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;

/** Tank tiers share their slot and container layout. Keep the center tank's entire component patch,
 * including edit mode and side settings that generic substance transfer does not migrate. */
public final class TankUpgradeRecipe extends WrappedShapedRecipe {
    public TankUpgradeRecipe(ShapedRecipe recipe) {
        super(recipe);
        if (getWidth() != 3 || getHeight() != 3 || recipe.getResultItem(null).getCount() != 1
              || !(recipe.getResultItem(null).getItem() instanceof ArmoryTanks.TankItem)) {
            throw new IllegalArgumentException("Expected a 3x3 recipe for one Armory tank");
        }
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        if (input.width() != 3 || input.height() != 3) return ItemStack.EMPTY;
        ItemStack center = input.getItem(4);
        if (!(center.getItem() instanceof BlockItem source)) return ItemStack.EMPTY;
        var result = getResultItem(provider);
        var target = ((ArmoryTanks.TankItem) result.getItem()).tanks().upgrade(source.getBlock());
        if (target == null || !result.is(target.asItem())) return ItemStack.EMPTY;
        return center.transmuteCopy(target.asItem(), 1);
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ArmoryTanks.UPGRADE.get();
    }
}
