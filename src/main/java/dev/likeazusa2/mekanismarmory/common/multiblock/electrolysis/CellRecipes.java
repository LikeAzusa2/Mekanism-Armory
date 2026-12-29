package dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.recipes.ElectrolysisRecipe;
import mekanism.common.block.attribute.Attribute;
import mekanism.common.block.attribute.AttributeEnergy;
import mekanism.common.recipe.MekanismRecipeType;
import mekanism.common.registries.MekanismBlocks;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.fluids.FluidStack;

public final class CellRecipes {
    public record Plan(ResourceLocation id, int input, long multiplier, ChemicalStack left, ChemicalStack right) {
        public ChemicalStack output(int i) { return i == 0 ? left : right; }

        public int cost() {
            long base = Math.max(1, Attribute.get(MekanismBlocks.ELECTROLYTIC_SEPARATOR.get(), AttributeEnergy.class).getUsage());
            return multiplier > (Cell.POWER + Cell.MAX_TANK) / base ? (Cell.POWER + Cell.MAX_TANK) + 1 : (int) (base * multiplier);
        }
    }

    private record Feed(FluidStack type) {
        @Override public boolean equals(Object o) {
            return o instanceof Feed f && FluidStack.isSameFluidSameComponents(type, f.type);
        }
        @Override public int hashCode() { return type.getFluid().hashCode(); }
    }

    private static final Map<RecipeManager, CellRecipes> INDEX = new WeakHashMap<>();
    private final List<RecipeHolder<ElectrolysisRecipe>> recipes;
    private final Map<Feed, List<Plan>> cache = new LinkedHashMap<>(32, .75F, true);
    private volatile boolean obsolete;

    private CellRecipes(RecipeManager manager) {
        recipes = manager.getAllRecipesFor(MekanismRecipeType.SEPARATING.get()).stream()
              .filter(r -> !r.value().isIncomplete()).sorted(Comparator.comparing(RecipeHolder::id)).toList();
    }

    public static synchronized CellRecipes get(RecipeManager manager) {
        return INDEX.computeIfAbsent(manager, CellRecipes::new);
    }

    public static synchronized void invalidate(RecipeManager manager) {
        var old = INDEX.remove(manager);
        if (old != null) old.obsolete = true;
    }

    public boolean obsolete() { return obsolete; }

    // Shared per recipe manager. Contents, not a changing tank volume, identify the feed.
    public List<Plan> from(FluidStack stack) {
        if (stack.isEmpty()) return List.of();
        var key = new Feed(stack.copyWithAmount(1));
        var cached = cache.get(key);
        if (cached != null) return cached;
        var found = new ArrayList<Plan>();
        for (var holder : recipes) {
            var recipe = holder.value();
            var ingredient = recipe.getInput();
            if (!ingredient.testType(key.type)) continue;
            long n = ingredient.getNeededAmount(key.type);
            if (n <= 0 || n > Cell.MAX_TANK || recipe.getEnergyMultiplier() <= 0) continue;
            var input = stack.copyWithAmount((int) n);
            if (!recipe.test(input)) continue;
            var out = recipe.getOutput(input);
            if (out.left().isEmpty() || out.right().isEmpty()) continue;
            found.add(new Plan(holder.id(), (int) n, recipe.getEnergyMultiplier(), out.left().copy(), out.right().copy()));
        }
        var result = List.copyOf(found);
        if (cache.size() >= 128) cache.remove(cache.keySet().iterator().next());
        cache.put(key, result);
        return result;
    }
}
