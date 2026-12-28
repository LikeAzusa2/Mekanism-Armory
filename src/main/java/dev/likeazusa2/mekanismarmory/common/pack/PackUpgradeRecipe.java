package dev.likeazusa2.mekanismarmory.common.pack;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunRecipes;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.common.recipe.WrappedShapedRecipe;
import mekanism.common.recipe.serializer.MekanismRecipeSerializer;
import mekanism.common.util.StorageUtils;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.neoforged.neoforge.registries.DeferredHolder;

public final class PackUpgradeRecipe extends WrappedShapedRecipe {
    public static final DeferredHolder<RecipeSerializer<?>, MekanismRecipeSerializer<PackUpgradeRecipe>> TYPE =
          ArmoryGunRecipes.RECIPE_SERIALIZERS.register("pack_upgrade", () -> MekanismRecipeSerializer.wrapped(PackUpgradeRecipe::new));

    static void register() { }

    public PackUpgradeRecipe(ShapedRecipe recipe) {
        super(recipe);
        if (getWidth() != 3 || getHeight() != 3 || !(recipe.getResultItem(null).getItem() instanceof AmmoPack))
            throw new IllegalArgumentException("Expected a 3x3 ammo pack upgrade");
    }

    @Override public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        if (input.width() != 3 || input.height() != 3) return ItemStack.EMPTY;
        ItemStack old = input.getItem(4);
        AmmoPack next = (AmmoPack) getResultItem(provider).getItem();
        if (!(old.getItem() instanceof AmmoPack from) || from.tier + 1 != next.tier || old.getCount() != 1) return ItemStack.EMPTY;
        ItemStack output = old.transmuteCopy(next, 1);
        var energy = StorageUtils.getEnergyContainer(output, 0);
        if (energy == null) return ItemStack.EMPTY;
        var tablet = StorageUtils.getEnergyContainer(input.getItem(7), 0);
        if (tablet != null && energy.insert(tablet.getEnergy(), Action.EXECUTE, AutomationType.MANUAL) != 0) return ItemStack.EMPTY;
        return output;
    }

    @Override public RecipeSerializer<?> getSerializer() { return TYPE.get(); }
}
