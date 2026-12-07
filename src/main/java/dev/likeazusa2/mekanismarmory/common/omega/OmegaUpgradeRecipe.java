package dev.likeazusa2.mekanismarmory.common.omega;

import com.mojang.serialization.MapCodec;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaRecipes;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.Level;

/** A recipe-book-visible shaped upgrade which transfers the actual input armor's components. */
public final class OmegaUpgradeRecipe extends ShapedRecipe {
    private final ItemStack output;

    public OmegaUpgradeRecipe(ShapedRecipe recipe) {
        super(recipe.getGroup(), recipe.category(), recipe.pattern, recipe.getResultItem(null).copy(), recipe.showNotification());
        output = recipe.getResultItem(null).copy();
        if (!(output.getItem() instanceof OmegaArmorItem) || output.getCount() != 1
              || recipe.getWidth() != 3 || recipe.getHeight() != 3) {
            throw new IllegalArgumentException("Omega upgrades require one Omega armor result and a 3x3 pattern");
        }
    }

    private boolean valid(CraftingInput input) {
        return input.width() == 3 && input.height() == 3 && pattern.matches(input)
              && input.getItem(4).getCount() == 1
              && input.getItem(4).is(OmegaArmorInterop.vanillaEquivalent(output.getItem()));
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return valid(input);
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        return valid(input) ? input.getItem(4).transmuteCopy(output.getItem(), 1) : ItemStack.EMPTY;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ArmoryOmegaRecipes.OMEGA_UPGRADE.get();
    }

    public static final class Serializer implements RecipeSerializer<OmegaUpgradeRecipe> {
        private static final MapCodec<OmegaUpgradeRecipe> CODEC = ShapedRecipe.Serializer.CODEC
              .xmap(OmegaUpgradeRecipe::new, recipe -> recipe);
        private static final StreamCodec<RegistryFriendlyByteBuf, OmegaUpgradeRecipe> STREAM_CODEC =
              ShapedRecipe.Serializer.STREAM_CODEC.map(OmegaUpgradeRecipe::new, recipe -> recipe);

        @Override
        public MapCodec<OmegaUpgradeRecipe> codec() {
            return CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, OmegaUpgradeRecipe> streamCodec() {
            return STREAM_CODEC;
        }
    }
}
