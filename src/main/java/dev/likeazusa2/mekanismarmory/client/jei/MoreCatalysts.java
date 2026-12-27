package dev.likeazusa2.mekanismarmory.client.jei;

import com.jerry.mekmm.client.recipe_viewer.MoreMachineRecipeViewerRecipeType;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryExtension;
import mekanism.client.recipe_viewer.jei.MekanismJEI;
import mekanism.client.recipe_viewer.type.RecipeViewerRecipeType;
import mezz.jei.api.registration.IRecipeCatalystRegistration;

final class MoreCatalysts {
    static void register(IRecipeCatalystRegistration registry) {
        for (var type: FactoryExtension.all()) {
            var category=switch(type.process()) {
                case "oxidizing" -> RecipeViewerRecipeType.OXIDIZING;
                case "dissolving" -> RecipeViewerRecipeType.DISSOLUTION;
                case "washing" -> RecipeViewerRecipeType.WASHING;
                case "crystallizing" -> RecipeViewerRecipeType.CRYSTALLIZING;
                case "pressurised_reacting" -> RecipeViewerRecipeType.REACTION;
                case "centrifuging" -> RecipeViewerRecipeType.CENTRIFUGING;
                case "liquifying" -> RecipeViewerRecipeType.NUTRITIONAL_LIQUIFICATION;
                case "pigment_extracting" -> RecipeViewerRecipeType.PIGMENT_EXTRACTING;
                case "painting" -> RecipeViewerRecipeType.PAINTING;
                case "planting" -> MoreMachineRecipeViewerRecipeType.PLANTING_STATION;
                case "lathing" -> MoreMachineRecipeViewerRecipeType.LATHE;
                case "stamping" -> MoreMachineRecipeViewerRecipeType.STAMPING;
                case "rolling_mill" -> MoreMachineRecipeViewerRecipeType.ROLLING_MILL;
                case "pressing" -> MoreMachineRecipeViewerRecipeType.PRESSING;
                case "recycling" -> MoreMachineRecipeViewerRecipeType.RECYCLER;
                case "replicating" -> MoreMachineRecipeViewerRecipeType.REPLICATOR;
                default -> throw new IllegalArgumentException(type.process());
            };
            registry.addRecipeCatalyst(type.block(),MekanismJEI.genericRecipeType(category));
        }
    }
}
