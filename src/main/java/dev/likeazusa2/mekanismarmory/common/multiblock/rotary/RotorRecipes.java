package dev.likeazusa2.mekanismarmory.common.multiblock.rotary;

import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.recipes.RotaryRecipe;
import mekanism.common.block.attribute.Attribute;
import mekanism.common.block.attribute.AttributeEnergy;
import mekanism.common.recipe.MekanismRecipeType;
import mekanism.common.registries.MekanismBlocks;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.fluids.FluidStack;

public final class RotorRecipes {
    public record Plan(ResourceLocation id, int input, int output, Product result) {}

    public static long cost() {
        return Math.max(1, Attribute.get(MekanismBlocks.ROTARY_CONDENSENTRATOR.get(), AttributeEnergy.class).getUsage());
    }

    private static final Map<RecipeManager, RotorRecipes> INDEX = new WeakHashMap<>();
    private final List<RecipeHolder<RotaryRecipe>> recipes;
    private final Map<Product, List<Plan>> cache = new LinkedHashMap<>(32, .75F, true);
    private volatile boolean obsolete;

    private RotorRecipes(RecipeManager manager) {
        recipes = manager.getAllRecipesFor(MekanismRecipeType.ROTARY.get()).stream()
              .filter(r -> !r.value().isIncomplete()).sorted(Comparator.comparing(RecipeHolder::id)).toList();
    }

    public static synchronized RotorRecipes get(RecipeManager manager) {
        return INDEX.computeIfAbsent(manager, RotorRecipes::new);
    }

    public static synchronized void invalidate(RecipeManager manager) {
        var old = INDEX.remove(manager);
        if (old != null) old.obsolete = true;
    }

    public boolean obsolete() { return obsolete; }

    // A complete, unit-sized stack identifies both the direction and the component-sensitive input.
    public List<Plan> from(Product feed) {
        if (feed.empty()) return List.of();
        var cached = cache.get(feed);
        if (cached != null) return cached;
        var found = new ArrayList<Plan>();
        for (var holder : recipes) {
            var r = holder.value();
            if (feed.gas()) {
                if (!r.hasChemicalToFluid() || !r.getChemicalInput().testType(feed.chemical())) continue;
                long n = r.getChemicalInput().getNeededAmount(feed.chemical());
                if (n <= 0 || n > Rotor.CAPACITY) continue;
                ChemicalStack input = feed.chemical().copyWithAmount(n);
                if (!r.test(input)) continue;
                var out = r.getFluidOutput(input);
                if (!out.isEmpty() && out.getAmount() <= Rotor.CAPACITY)
                    found.add(new Plan(holder.id(), (int)n, out.getAmount(), Product.of(out)));
            } else {
                if (!r.hasFluidToChemical() || !r.getFluidInput().testType(feed.fluid())) continue;
                long n = r.getFluidInput().getNeededAmount(feed.fluid());
                if (n <= 0 || n > Rotor.CAPACITY) continue;
                FluidStack input = feed.fluid().copyWithAmount((int)n);
                if (!r.test(input)) continue;
                var out = r.getChemicalOutput(input);
                if (!out.isEmpty() && out.getAmount() <= Rotor.CAPACITY)
                    found.add(new Plan(holder.id(), (int)n, (int)out.getAmount(), Product.of(out)));
            }
        }
        var result = List.copyOf(found);
        if (cache.size() >= 128) cache.remove(cache.keySet().iterator().next());
        cache.put(feed, result);
        return result;
    }
}
