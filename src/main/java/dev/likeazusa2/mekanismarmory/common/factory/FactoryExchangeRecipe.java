package dev.likeazusa2.mekanismarmory.common.factory;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;

/** Cross-branch conversion is only safe for a pristine block. Slot layouts and upgrade sets differ. */
public final class FactoryExchangeRecipe extends ShapedRecipe {
    private FactoryExchangeRecipe(ShapedRecipe recipe) {
        super(recipe.getGroup(),recipe.category(),recipe.pattern,recipe.getResultItem(null).copy(),recipe.showNotification());
        if (getWidth()!=3 || getHeight()!=3)throw new IllegalArgumentException("Expected a centered factory");
    }

    private boolean valid(CraftingInput input) {
        return input.width()==3 && input.height()==3 && input.getItem(4).getComponentsPatch().isEmpty() && pattern.matches(input);
    }

    @Override public boolean matches(CraftingInput input,Level level) {return valid(input);}
    @Override public ItemStack assemble(CraftingInput input,HolderLookup.Provider registries) {
        return valid(input)?super.assemble(input,registries):ItemStack.EMPTY;
    }
    @Override public RecipeSerializer<?> getSerializer() {return ArmoryFactories.EXCHANGE.get();}

    public static final class Serializer implements RecipeSerializer<FactoryExchangeRecipe> {
        private static final MapCodec<FactoryExchangeRecipe> CODEC=ShapedRecipe.Serializer.CODEC.xmap(FactoryExchangeRecipe::new,r->r);
        private static final StreamCodec<RegistryFriendlyByteBuf,FactoryExchangeRecipe> STREAM=
              ShapedRecipe.Serializer.STREAM_CODEC.map(FactoryExchangeRecipe::new,r->r);
        @Override public MapCodec<FactoryExchangeRecipe> codec() {return CODEC;}
        @Override public StreamCodec<RegistryFriendlyByteBuf,FactoryExchangeRecipe> streamCodec() {return STREAM;}
    }
}
