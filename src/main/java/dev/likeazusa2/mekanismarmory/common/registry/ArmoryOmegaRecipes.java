package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaUpgradeRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.neoforged.neoforge.registries.DeferredHolder;

public final class ArmoryOmegaRecipes {
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<OmegaUpgradeRecipe>> OMEGA_UPGRADE =
          ArmoryGunRecipes.RECIPE_SERIALIZERS.register("omega_upgrade", OmegaUpgradeRecipe.Serializer::new);

    private ArmoryOmegaRecipes() {
    }

    public static void register() {
    }
}
