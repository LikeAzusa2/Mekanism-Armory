package dev.likeazusa2.mekanismarmory.common.recipe;

import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.level.Level;

/** The station owns its tanks or inventory. These operations never match a vanilla crafting grid. */
interface StationRecipe extends Recipe<RecipeInput> {
    @Override default boolean matches(RecipeInput input, Level level) { return false; }
    @Override default boolean canCraftInDimensions(int width, int height) { return false; }
    @Override default boolean isSpecial() { return true; }
    @Override default ItemStack assemble(RecipeInput input, HolderLookup.Provider registries) { return getResultItem(registries); }
    @Override default ItemStack getResultItem(HolderLookup.Provider registries) { return ItemStack.EMPTY; }
}
