package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.recipe.MagazineRefillRecipe;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Recipe serializer registration of the Meka-Rifle.
 *
 * <p>The magazine refill is a native special crafting recipe: it is serialized by the vanilla
 * {@link SimpleCraftingRecipeSerializer} with no fields of its own, so its data file only carries the serializer id
 * {@code mekanismarmory:magazine_refill} and the crafting category. The serializer is registered from the mod constructor.
 */
public final class ArmoryGunRecipes {

    /**
     * Deferred register of the gun recipe serializers, registered from the mod constructor.
     */
    public static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS = DeferredRegister.create(
          Registries.RECIPE_SERIALIZER, MekanismArmory.MOD_ID);

    /**
     * The magazine refill serializer, {@code mekanismarmory:magazine_refill}.
     */
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<MagazineRefillRecipe>> MAGAZINE_REFILL = RECIPE_SERIALIZERS.register(
          "magazine_refill", () -> new SimpleCraftingRecipeSerializer<>(MagazineRefillRecipe::new));

    private ArmoryGunRecipes() {
    }
}
