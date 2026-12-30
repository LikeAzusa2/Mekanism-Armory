package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.recipe.PlantRecipe;
import dev.likeazusa2.mekanismarmory.common.recipe.StationRecipes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;

/** A single registered fusion process has two views. Both refer to the same fuel and catalyst schedule. */
public final class MultiblockRecipeView {
    public final MegastructureKind kind;
    public final String name;
    public final int ticks;
    public final long energyPerTick;
    public final boolean boosted;
    public final PlantRecipe recipe;
    private final String key;
    private final ResourceLocation id;

    private MultiblockRecipeView(RecipeHolder<PlantRecipe> holder, boolean boosted) {
        recipe = holder.value();
        kind = recipe.machine();
        this.boosted = boosted;
        String mode = kind.name().toLowerCase(Locale.ROOT);
        name = boosted ? "fusion_catalyzed" : mode;
        boolean builtin = holder.id().equals(MekanismArmory.id("plant/" + mode));
        key = builtin ? name : holder.id() + (boosted ? "#boosted" : "");
        id = builtin ? MekanismArmory.id("jei/multiblock/" + name)
              : holder.id().withPrefix(boosted ? "jei/catalyzed/" : "jei/plant/");
        ticks = boosted ? recipe.catalyst().orElseThrow().ticks() : recipe.ticks();
        energyPerTick = boosted ? recipe.catalyst().orElseThrow().energyPerTick() : recipe.energyPerTick();
    }

    public static List<MultiblockRecipeView> from(StationRecipes catalog) {
        List<MultiblockRecipeView> views = new ArrayList<>();
        for (var kind : MegastructureKind.values()) {
            for (var holder : catalog.routes(kind).entries()) {
                views.add(new MultiblockRecipeView(holder, false));
                if (holder.value().catalyst().isPresent()) views.add(new MultiblockRecipeView(holder, true));
            }
        }
        return List.copyOf(views);
    }

    public static Codec<MultiblockRecipeView> codec(Supplier<List<MultiblockRecipeView>> current) {
        return Codec.STRING.comapFlatMap(key -> current.get().stream().filter(r -> r.key.equals(key)).findFirst()
              .map(DataResult::success).orElseGet(() -> DataResult.error(() -> "Unknown Armory process: " + key)), r -> r.key);
    }

    public ResourceLocation id() { return id; }
    public List<ChemicalStack> inputs() {
        if (boosted) return List.of(recipe.primary().stack(ticks), recipe.secondary().stack(ticks),
              recipe.catalyst().orElseThrow().input().stack());
        return recipe.inputs().stream().map(PlantRecipe.Port::stack).toList();
    }
    public ChemicalStack output() { return recipe.output().map(PlantRecipe.Port::stack).orElse(ChemicalStack.EMPTY); }
    public long energy() { return energyPerTick * ticks; }
}
