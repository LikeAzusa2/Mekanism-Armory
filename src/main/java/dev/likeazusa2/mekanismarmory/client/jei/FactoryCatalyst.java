package dev.likeazusa2.mekanismarmory.client.jei;

import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import java.util.ArrayList;
import java.util.List;
import mekanism.client.recipe_viewer.jei.MekanismJEI;
import mekanism.client.recipe_viewer.type.RecipeViewerRecipeType;
import mekanism.common.content.blocktype.FactoryType;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import net.minecraft.world.item.Item;

/** Register factories as machines for Mekanism processes independently of their crafting recipes. */
record FactoryCatalyst(FactoryType type, Item item) {
    static final List<FactoryCatalyst> ALL = factories();

    private static List<FactoryCatalyst> factories() {
        List<FactoryCatalyst> factories = new ArrayList<>();
        for (FactoryType type : FactoryType.values()) {
            for (Rank rank : Rank.values()) {
                factories.add(new FactoryCatalyst(type, rank.block(type).asItem()));
            }
        }
        return List.copyOf(factories);
    }

    void registerCatalyst(IRecipeCatalystRegistration registration) {
        var primary = MekanismJEI.genericRecipeType(switch (type) {
            case CRUSHING -> RecipeViewerRecipeType.CRUSHING;
            case ENRICHING -> RecipeViewerRecipeType.ENRICHING;
            case SMELTING -> RecipeViewerRecipeType.SMELTING;
            case COMBINING -> RecipeViewerRecipeType.COMBINING;
            case COMPRESSING -> RecipeViewerRecipeType.COMPRESSING;
            case PURIFYING -> RecipeViewerRecipeType.PURIFYING;
            case INJECTING -> RecipeViewerRecipeType.INJECTING;
            case INFUSING -> RecipeViewerRecipeType.METALLURGIC_INFUSING;
            case SAWING -> RecipeViewerRecipeType.SAWING;
        });
        // Mirror Mek's secondary categories, including furnace recipes and solid chemical sources.
        switch (type) {
            case SMELTING -> registration.addRecipeCatalyst(item, primary, RecipeTypes.SMELTING);
            case COMPRESSING, PURIFYING, INJECTING, INFUSING ->
                  registration.addRecipeCatalyst(item, primary, MekanismJEI.genericRecipeType(RecipeViewerRecipeType.CHEMICAL_CONVERSION));
            default -> registration.addRecipeCatalyst(item, primary);
        }
    }
}
