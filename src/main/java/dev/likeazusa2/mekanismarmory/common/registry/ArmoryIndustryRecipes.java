package dev.likeazusa2.mekanismarmory.common.registry;

import com.mojang.serialization.MapCodec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import dev.likeazusa2.mekanismarmory.common.recipe.PlantRecipe;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ArmoryIndustryRecipes {
    public static final DeferredRegister<RecipeType<?>> TYPES = DeferredRegister.create(Registries.RECIPE_TYPE, MekanismArmory.MOD_ID);
    public static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS = DeferredRegister.create(Registries.RECIPE_SERIALIZER, MekanismArmory.MOD_ID);
    public static final DeferredHolder<RecipeType<?>, RecipeType<ArmoryIndustryRecipe>> TYPE = TYPES.register("industry",
          () -> RecipeType.simple(MekanismArmory.id("industry")));
    public static final DeferredHolder<RecipeType<?>, RecipeType<PlantRecipe>> PLANT = TYPES.register("plant",
          () -> RecipeType.simple(MekanismArmory.id("plant")));
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<ArmoryIndustryRecipe>> SERIALIZER =
          SERIALIZERS.register("industry", () -> serializer(ArmoryIndustryRecipe.CODEC));
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<PlantRecipe>> PLANT_SERIALIZER =
          SERIALIZERS.register("plant", () -> serializer(PlantRecipe.CODEC));

    private static <T extends Recipe<?>> RecipeSerializer<T> serializer(MapCodec<T> codec) {
        return new RecipeSerializer<>() {
            private final StreamCodec<RegistryFriendlyByteBuf, T> stream =
                  net.minecraft.network.codec.ByteBufCodecs.fromCodecWithRegistries(codec.codec());
            @Override public MapCodec<T> codec() { return codec; }
            @Override public StreamCodec<RegistryFriendlyByteBuf, T> streamCodec() { return stream; }
        };
    }

    private ArmoryIndustryRecipes() {}
}
