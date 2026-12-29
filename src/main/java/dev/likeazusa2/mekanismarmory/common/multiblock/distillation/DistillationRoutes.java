package dev.likeazusa2.mekanismarmory.common.multiblock.distillation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.recipes.FluidToFluidRecipe;
import mekanism.api.recipes.RotaryRecipe;
import mekanism.api.recipes.ingredients.FluidStackIngredient;
import mekanism.common.recipe.MekanismRecipeType;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

/** Recipe-manager scoped. No references to levels or towers. All stack keys are unit-sized snapshots. */
public final class DistillationRoutes {
    public record Product(FluidStack fluid, ChemicalStack chemical) {
        public static final Product EMPTY = new Product(FluidStack.EMPTY, ChemicalStack.EMPTY);

        public static Product of(FluidStack stack) { return new Product(stack.copyWithAmount(1), ChemicalStack.EMPTY); }
        public static Product of(ChemicalStack stack) { return new Product(FluidStack.EMPTY, stack.copyWithAmount(1)); }
        public boolean gas() { return !chemical.isEmpty(); }
        public boolean empty() { return fluid.isEmpty() && chemical.isEmpty(); }
        public Component name() { return gas() ? chemical.getTextComponent() : fluid.getHoverName(); }
        @Override public boolean equals(Object object) {
            return object instanceof Product p && (gas() ? p.gas() && ChemicalStack.isSameChemical(chemical, p.chemical)
                  : !p.gas() && FluidStack.isSameFluidSameComponents(fluid, p.fluid));
        }
        @Override public int hashCode() {
            return gas() ? chemical.getChemical().hashCode() : fluid.getFluid().hashCode();
        }
        CompoundTag save(HolderLookup.Provider lookup) {
            var tag = new CompoundTag();
            if (gas()) tag.put("Chemical", chemical.save(lookup));
            else if (!empty()) tag.put("Fluid", fluid.save(lookup));
            return tag;
        }
        static Product load(HolderLookup.Provider lookup, CompoundTag tag) {
            if (tag.contains("Chemical")) return of(ChemicalStack.parseOptional(lookup, tag.getCompound("Chemical")));
            if (tag.contains("Fluid")) return of(FluidStack.parseOptional(lookup, tag.getCompound("Fluid")));
            return EMPTY;
        }
    }

    public record Route(Product product, int input, int output, int work, int steps, FluidStack condensate) { }
    private record Step(ResourceLocation id, FluidStackIngredient ingredient, @Nullable FluidToFluidRecipe evaporation,
                        @Nullable RotaryRecipe rotary) { }
    private record Node(Route route, @Nullable Node parent, @Nullable ResourceLocation via) {
        boolean repeats(FluidStack next, ResourceLocation id) {
            for (Node n = this; n != null; n = n.parent) {
                if (id.equals(n.via) || FluidStack.isSameFluidSameComponents(n.route.product.fluid, next)) return true;
            }
            return false;
        }
    }

    private static final Map<RecipeManager, DistillationRoutes> INDEX = new WeakHashMap<>();
    private final Map<Fluid, List<Step>> inputs = new IdentityHashMap<>();
    private final List<Step> custom = new ArrayList<>();
    private final Map<Product, List<Route>> cache = new LinkedHashMap<>(32, .75F, true);
    private volatile boolean obsolete;

    private DistillationRoutes(RecipeManager manager) {
        var steps = new ArrayList<Step>();
        for (var holder : manager.getAllRecipesFor(MekanismRecipeType.EVAPORATING.get())) {
            var recipe = holder.value();
            if (!recipe.isIncomplete()) steps.add(new Step(holder.id(), recipe.getInput(), recipe, null));
        }
        for (var holder : manager.getAllRecipesFor(MekanismRecipeType.ROTARY.get())) {
            var recipe = holder.value();
            if (recipe.hasFluidToChemical() && !recipe.isIncomplete()) {
                steps.add(new Step(holder.id(), recipe.getFluidInput(), null, recipe));
            }
        }
        steps.sort(Comparator.comparing(Step::id));
        for (var step : steps) {
            if (!step.ingredient.ingredient().ingredient().isSimple()) {
                // A custom ingredient may accept component combinations its sample list does not enumerate.
                custom.add(step);
                continue;
            }
            for (var stack : step.ingredient.getRepresentations()) {
                var list = inputs.computeIfAbsent(stack.getFluid(), key -> new ArrayList<>());
                if (list.isEmpty() || list.getLast() != step) list.add(step);
            }
        }
        if (!custom.isEmpty()) for (var list : inputs.values()) {
            list.addAll(custom);
            list.sort(Comparator.comparing(Step::id));
        }
    }

    public static synchronized DistillationRoutes get(RecipeManager manager) {
        return INDEX.computeIfAbsent(manager, DistillationRoutes::new);
    }

    public static synchronized void invalidate(RecipeManager manager) {
        var old = INDEX.remove(manager);
        if (old != null) old.obsolete = true;
    }

    public boolean obsolete() { return obsolete; }

    public List<Route> from(FluidStack feed) {
        if (feed.isEmpty()) return List.of();
        var key = Product.of(feed);
        var result = cache.get(key);
        if (result == null) {
            result = resolve(key);
            if (cache.size() >= 128) cache.remove(cache.keySet().iterator().next());
            cache.put(key, result);
        }
        return result;
    }

    // Breadth first, stable recipe ID tie-break. A chemical terminal can never loop back via condensation.
    private List<Route> resolve(Product feed) {
        var queue = new ArrayDeque<Node>();
        var found = new LinkedHashMap<Product, Route>();
        queue.add(new Node(new Route(feed, 1, 1, 0, 0, feed.fluid), null, null));
        while (!queue.isEmpty()) {
            Node node = queue.removeFirst();
            Route previous = node.route;
            FluidStack type = previous.product.fluid;
            for (var step : inputs.getOrDefault(type.getFluid(), custom)) {
                if (!step.ingredient.testType(type)) continue;
                long needed = step.ingredient.getNeededAmount(type);
                if (needed <= 0 || needed > Integer.MAX_VALUE) continue;
                FluidStack input = type.copyWithAmount((int) needed);
                Product product;
                long produced;
                if (step.evaporation != null) {
                    if (!step.evaporation.test(input)) continue;
                    var stack = step.evaporation.getOutput(input);
                    if (stack.isEmpty() || node.repeats(stack, step.id)) continue;
                    product = Product.of(stack);
                    produced = stack.getAmount();
                } else {
                    if (!step.rotary.test(input)) continue;
                    var stack = step.rotary.getChemicalOutput(input);
                    if (stack.isEmpty()) continue;
                    product = Product.of(stack);
                    produced = stack.getAmount();
                }
                if (found.containsKey(product)) continue;
                // Match whole upstream and downstream operations, including non-unit yields.
                long divisor = gcd(previous.output, needed);
                long upstream = needed / divisor, downstream = previous.output / divisor;
                long totalInput = previous.input * upstream;
                long work = previous.work * upstream + downstream;
                if (totalInput > Tower.MAX_TANK || work > (Tower.POWER + Tower.MAX_TANK) / Tower.JOULES || produced > Tower.MAX_TANK / downstream) continue;
                var route = new Route(product, (int) totalInput, (int) (produced * downstream), (int) work,
                      previous.steps + 1, product.gas() ? type : product.fluid);
                found.put(product, route);
                if (!product.gas()) queue.addLast(new Node(route, node, step.id));
            }
        }
        return List.copyOf(found.values());
    }

    private static long gcd(long a, long b) {
        while (b != 0) {
            long r = a % b;
            a = b;
            b = r;
        }
        return a;
    }

    public static @Nullable Route find(List<Route> routes, Product target) {
        for (var route : routes) if (route.product.equals(target)) return route;
        return null;
    }
}
