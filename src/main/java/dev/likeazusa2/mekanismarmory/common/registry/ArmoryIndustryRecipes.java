package dev.likeazusa2.mekanismarmory.common.registry;

import com.mojang.serialization.MapCodec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ArmoryIndustryRecipes {
    public static final DeferredRegister<RecipeType<?>> TYPES = DeferredRegister.create(Registries.RECIPE_TYPE, MekanismArmory.MOD_ID);
    public static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS = DeferredRegister.create(Registries.RECIPE_SERIALIZER, MekanismArmory.MOD_ID);
    public static final DeferredHolder<RecipeType<?>, RecipeType<ArmoryIndustryRecipe>> TYPE = TYPES.register("industry",
          () -> RecipeType.simple(MekanismArmory.id("industry")));
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<ArmoryIndustryRecipe>> SERIALIZER = SERIALIZERS.register("industry",
          () -> new RecipeSerializer<>() {
              @Override
              public MapCodec<ArmoryIndustryRecipe> codec() {
                  return ArmoryIndustryRecipe.CODEC;
              }

              @Override
              public StreamCodec<RegistryFriendlyByteBuf, ArmoryIndustryRecipe> streamCodec() {
                  return ArmoryIndustryRecipe.STREAM_CODEC;
              }
          });

    private ArmoryIndustryRecipes() {
    }
}
