package dev.likeazusa2.mekanismarmory.common.recipe;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMachine;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRecipes;
import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.SizedIngredient;

/** A complete operation: ingredients and output are counted per operation, never per tick. */
public record ArmoryIndustryRecipe(ArmoryIndustryMachine machine, List<SizedIngredient> inputs, ItemStack result, int ticks)
      implements Recipe<RecipeInput> {
    private static final Codec<ArmoryIndustryMachine> MACHINE_CODEC = Codec.STRING.xmap(
          value -> ArmoryIndustryMachine.valueOf(value.toUpperCase(java.util.Locale.ROOT)),
          value -> value.name().toLowerCase(java.util.Locale.ROOT));
    public static final MapCodec<ArmoryIndustryRecipe> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
          MACHINE_CODEC.fieldOf("machine").forGetter(ArmoryIndustryRecipe::machine),
          SizedIngredient.FLAT_CODEC.listOf().fieldOf("inputs").forGetter(ArmoryIndustryRecipe::inputs),
          ItemStack.CODEC.fieldOf("output").forGetter(ArmoryIndustryRecipe::result),
          Codec.intRange(1, 100_000).fieldOf("ticks").forGetter(ArmoryIndustryRecipe::ticks)
    ).apply(instance, ArmoryIndustryRecipe::new));
    public static final StreamCodec<RegistryFriendlyByteBuf, ArmoryIndustryRecipe> STREAM_CODEC =
          net.minecraft.network.codec.ByteBufCodecs.fromCodecWithRegistries(CODEC.codec());

    public ArmoryIndustryRecipe {
        inputs = List.copyOf(inputs);
        result = result.copy();
        if (inputs.isEmpty() || inputs.size() > machine.inputs || result.isEmpty() || ticks < 1 || ticks > 100_000
              || result.getCount() > result.getMaxStackSize()) {
            throw new IllegalArgumentException("Invalid industrial operation");
        }
    }

    /** Allocate each ingredient once across input slots; surplus remains in place. */
    public int[] consumption(RecipeInput input) {
        int[] consumed = new int[input.size()];
        for (int i = 0; i < inputs.size(); i++) {
            SizedIngredient ingredient = inputs.get(i);
            int needed = ingredient.count();
            for (int slot = 0; slot < input.size() && needed > 0; slot++) {
                ItemStack stack = input.getItem(slot);
                if (ingredient.ingredient().test(stack)) {
                    int take = Math.min(needed, stack.getCount() - consumed[slot]);
                    consumed[slot] += take;
                    needed -= take;
                }
            }
            if (needed != 0) {
                if (i == 0) return null;
                // Most recipes have disjoint inputs. Only retry if a previous ingredient took a matching stack.
                for (int slot = 0; slot < input.size(); slot++) {
                    if (consumed[slot] > 0 && ingredient.ingredient().test(input.getItem(slot))) {
                        return new IndustryMaterials(inputs, input, 1).match(input.size()).consumption();
                    }
                }
                return null;
            }
        }
        return consumed;
    }

    @Override
    public boolean matches(RecipeInput input, Level level) {
        return consumption(input) != null;
    }

    @Override
    public ItemStack assemble(RecipeInput input, HolderLookup.Provider registries) {
        return result.copy();
    }

    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        return result.copy();
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return width * height >= inputs.size();
    }

    @Override
    public boolean isSpecial() {
        return true;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return ArmoryIndustryRecipes.SERIALIZER.get();
    }

    @Override
    public RecipeType<?> getType() {
        return ArmoryIndustryRecipes.TYPE.get();
    }
}
