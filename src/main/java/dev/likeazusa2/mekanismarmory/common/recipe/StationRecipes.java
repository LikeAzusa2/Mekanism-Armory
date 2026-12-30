package dev.likeazusa2.mekanismarmory.common.recipe;

import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRecipes;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import mekanism.api.chemical.Chemical;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;

/** One index per logical side and reload. No world or manager references in the cached value. */
public final class StationRecipes {
    private static final Map<RecipeManager, StationRecipes> CACHE = new WeakHashMap<>();
    private final Map<MegastructureKind, Routes> routes = new EnumMap<>(MegastructureKind.class);
    private volatile boolean obsolete;

    public static final class Routes {
        private final Map<Chemical, RecipeHolder<PlantRecipe>> primary = new IdentityHashMap<>();
        private final Set<Chemical> secondary = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<Chemical> auxiliary = Collections.newSetFromMap(new IdentityHashMap<>());
        private final List<RecipeHolder<PlantRecipe>> entries;
        // Encode once per catalog. A save can safely retain a missing add-on input without decoding its registry entry.
        private final Map<PlantRecipe, CompoundTag> terms = new IdentityHashMap<>();
        private final Map<CompoundTag, PlantRecipe> paid = new HashMap<>();

        private Routes(List<RecipeHolder<PlantRecipe>> recipes) {
            for (var recipe : recipes) {
                var old = primary.putIfAbsent(recipe.value().primary().chemical(), recipe);
                if (old != null) conflict(recipe, old);
            }
            entries = recipes.stream().filter(r -> primary.get(r.value().primary().chemical()) == r).toList();
            for (var holder : entries) {
                var r = holder.value();
                var tag = (CompoundTag) PlantRecipe.CODEC.codec().encodeStart(NbtOps.INSTANCE, r).getOrThrow();
                if (r.inputs().size() > 1) secondary.add(r.secondary().chemical());
                r.output().ifPresent(out -> auxiliary.add(out.chemical()));
                r.catalyst().ifPresent(c -> auxiliary.add(c.input().chemical()));
                terms.put(r, tag);
                paid.put(tag, r);
            }
        }

        public List<RecipeHolder<PlantRecipe>> entries() { return entries; }
        public PlantRecipe find(Chemical input) {
            var holder = primary.get(input);
            return holder == null ? null : holder.value();
        }
        /** Shared immutable by convention. Only the save boundary copies the tag. */
        public CompoundTag terms(PlantRecipe recipe) { return terms.get(recipe); }
        public PlantRecipe resume(CompoundTag saved) { return paid.get(saved); }
        public PlantRecipe first() { return entries.isEmpty() ? null : entries.getFirst().value(); }
        public boolean accepts(Chemical chemical, int port, PlantRecipe selected) {
            if (port == 0) return primary.containsKey(chemical);
            if (selected != null) return matches(selected, chemical, port);
            return (port == 1 ? secondary : auxiliary).contains(chemical);
        }
        private static boolean matches(PlantRecipe r, Chemical chemical, int port) {
            if (port == 1) return r.inputs().size() > 1 && r.secondary().chemical() == chemical;
            return r.output().isPresent() ? r.product().chemical() == chemical
                  : r.catalyst().isPresent() && r.catalyst().get().input().chemical() == chemical;
        }
    }

    private static void conflict(RecipeHolder<?> ignored, RecipeHolder<?> kept) {
        com.mojang.logging.LogUtils.getLogger().warn("Ignoring ambiguous station recipe {} (same primary input as {})", ignored.id(), kept.id());
    }

    private static final Comparator<RecipeHolder<?>> ORDER = Comparator
          .comparing((RecipeHolder<?> r) -> !r.id().getNamespace().equals(dev.likeazusa2.mekanismarmory.MekanismArmory.MOD_ID))
          .thenComparing(RecipeHolder::id);

    private StationRecipes(RecipeManager manager) {
        var plants = manager.getAllRecipesFor(ArmoryIndustryRecipes.PLANT.get());
        for (var kind : MegastructureKind.values()) {
            routes.put(kind, new Routes(plants.stream().filter(r -> r.value().machine() == kind)
                  .sorted(ORDER).toList()));
        }
    }

    public static synchronized StationRecipes get(RecipeManager manager) {
        return CACHE.computeIfAbsent(manager, StationRecipes::new);
    }
    public static synchronized void invalidate(RecipeManager manager) {
        var old = CACHE.remove(manager);
        if (old != null) old.obsolete = true;
    }

    public boolean obsolete() { return obsolete; }
    public Routes routes(MegastructureKind kind) { return routes.get(kind); }
}
