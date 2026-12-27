package dev.likeazusa2.mekanismarmory.client.multiblock;

import mekanism.api.chemical.ChemicalStack;
import mekanism.api.recipes.ElectrolysisRecipe;
import mekanism.api.recipes.ElectrolysisRecipe.ElectrolysisRecipeOutput;
import mekanism.common.registries.MekanismChemicals;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

/**
 * Client-side visual state for one chamber. Supply the selected recipe and its actual input
 * when processing changes, never search for a recipe in a render pass. The stored sprite
 * name is resolved against the current atlas, so no sprite survives a resource reload.
 */
public final class ElectrolysisAppearance {
    private static final ResourceLocation MISSING = ResourceLocation.withDefaultNamespace("missingno");
    private static final Product NONE = new Product(0xFFFFFF, 0, false);

    public record Product(int rgb, long amount, boolean deposit) {
        private static Product of(ChemicalStack stack) {
            if (stack.isEmpty()) return NONE;
            var chemical = stack.getChemical();
            return new Product(chemical.getTint() & 0xFFFFFF, stack.getAmount(), chemical == MekanismChemicals.SODIUM.value());
        }
    }

    public record Profile(ResourceLocation still, int argb, Product left, Product right) {
        // Cast before addition. Two valid long amounts can overflow a signed long when summed.
        public double leftShare() {
            double total = (double) left.amount + right.amount;
            return total == 0 ? 0 : left.amount / total;
        }

        public double rightShare() {
            double total = (double) left.amount + right.amount;
            return total == 0 ? 0 : right.amount / total;
        }
    }

    private FluidStack source = FluidStack.EMPTY;
    private @Nullable ElectrolysisRecipe selected;
    private @Nullable Profile current;

    @Nullable
    public Profile current() {
        return current;
    }

    /** Use normalized recipe input, not the tank's changing fill level. Null recipe means liquid only. */
    @Nullable
    public Profile update(FluidStack input, @Nullable ElectrolysisRecipe recipe) {
        if (input.isEmpty()) {
            clear();
            return null;
        }
        if (current != null && recipe == selected && FluidStack.isSameFluidSameComponents(source, input)
              && source.getAmount() == input.getAmount()) {
            return current;
        }
        ElectrolysisRecipeOutput output = recipe == null ? null : recipe.getOutput(input);
        return set(input, recipe, output);
    }

    /** For input-dependent recipes or server-synced outputs, refresh on the actual output change. */
    @Nullable
    public Profile updateProducts(FluidStack input, ElectrolysisRecipeOutput output) {
        if (input.isEmpty()) {
            clear();
            return null;
        }
        return set(input, null, output);
    }

    private Profile set(FluidStack input, @Nullable ElectrolysisRecipe recipe, @Nullable ElectrolysisRecipeOutput output) {
        var extension = IClientFluidTypeExtensions.of(input.getFluid());
        var still = extension.getStillTexture(input);
        var next = new Profile(still == null ? MISSING : still, extension.getTintColor(input),
              output == null ? NONE : Product.of(output.left()), output == null ? NONE : Product.of(output.right()));
        // Explicit outputs have no recipe key. They must never hit the liquid-only cache.
        source = recipe == null && output != null ? FluidStack.EMPTY : input.copy();
        selected = recipe;
        current = next;
        return next;
    }

    /** Release cached recipe instances on unload or resource/data reload. */
    public void clear() {
        source = FluidStack.EMPTY;
        selected = null;
        current = null;
    }
}
