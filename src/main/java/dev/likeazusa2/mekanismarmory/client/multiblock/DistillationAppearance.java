package dev.likeazusa2.mekanismarmory.client.multiblock;

import mekanism.api.recipes.FluidToFluidRecipe;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

/** One cache per tower. Feed in the selected evaporation step, before optional gas conversion. */
public final class DistillationAppearance {
    public record Liquid(ResourceLocation still, ResourceLocation flowing, int argb) {
        static Liquid read(FluidStack stack) {
            var extension = IClientFluidTypeExtensions.of(stack.getFluid());
            var still = extension.getStillTexture(stack);
            var flow = extension.getFlowingTexture(stack);
            if (still == null) still = flow == null ? ResourceLocation.withDefaultNamespace("missingno") : flow;
            return new Liquid(still, flow == null ? still : flow, extension.getTintColor(stack));
        }
    }

    public record Profile(Liquid feed, Liquid condensate) {
    }

    private FluidStack input = FluidStack.EMPTY;
    private FluidStack product = FluidStack.EMPTY;
    private @Nullable FluidToFluidRecipe selected;
    private @Nullable Profile current;

    /** Only evaluate a selected recipe against the matching per-operation input, never per frame. */
    public void select(FluidStack feed, @Nullable FluidToFluidRecipe recipe) {
        if (recipe == null || feed.isEmpty()) {
            clear();
        } else if (selected != recipe || feed.getAmount() != input.getAmount() || !FluidStack.isSameFluidSameComponents(feed, input)) {
            if (!recipe.test(feed)) {
                clear();
                return;
            }
            update(feed, recipe.getOutput(feed));
            if (current != null) selected = recipe;
        }
    }

    /** Use the actual output for a multi-stage process or a dynamic recipe. Tank levels do not affect tint. */
    public void update(FluidStack feed, FluidStack condensate) {
        selected = null;
        if (feed.isEmpty() || condensate.isEmpty()) {
            clear();
            return;
        }
        if (current != null && FluidStack.isSameFluidSameComponents(input, feed)
              && FluidStack.isSameFluidSameComponents(product, condensate)) return;
        input = feed.copy();
        product = condensate.copy();
        current = new Profile(Liquid.read(feed), Liquid.read(condensate));
    }

    public @Nullable Profile current() {
        return current;
    }

    /** Drop cached recipe references on unload, resource reload or recipe reload. */
    public void clear() {
        selected = null;
        input = product = FluidStack.EMPTY;
        current = null;
    }
}
