package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import java.util.List;
import mekanism.client.gui.element.gauge.GaugeType;
import mekanism.client.gui.element.gauge.GuiChemicalGauge;
import mekanism.client.gui.element.gauge.GuiGauge;
import mekanism.client.gui.element.progress.GuiProgress;
import mekanism.client.gui.element.progress.ProgressType;
import mekanism.client.gui.element.slot.GuiSlot;
import mekanism.client.gui.element.slot.SlotType;
import mekanism.client.recipe_viewer.jei.BaseRecipeCategory;
import mekanism.common.tile.component.config.DataType;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.ICodecHelper;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** The native painting layout: chemical and empty container on the left, filled container on the right. */
final class CanisterRecipeCategory extends BaseRecipeCategory<CanisterRecipeView> {
    private final GuiGauge<?> chemical;
    private final GuiSlot input;
    private final GuiSlot output;
    private final GuiProgress arrow;

    CanisterRecipeCategory(IGuiHelper helper) {
        super(helper, ArmoryJeiPlugin.CANISTER_FILLING, Component.translatable("jei.mekanismarmory.canister_filling"),
              helper.createDrawableIngredient(VanillaTypes.ITEM_STACK, ArmoryGunItems.ACID_CANISTER.asStack()), 0, 0, 160, 78);
        chemical = addElement(GuiChemicalGauge.getDummy(GaugeType.STANDARD.with(DataType.INPUT), this, 25, 13));
        input = addSlot(SlotType.INPUT, 45, 35);
        output = addSlot(SlotType.OUTPUT, 116, 35);
        arrow = addConstantProgress(ProgressType.LARGE_RIGHT, 64, 39);
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, CanisterRecipeView recipe, IFocusGroup focuses) {
        initChemical(builder, RecipeIngredientRole.INPUT, chemical, List.of(recipe.chemical())).setSlotName("chemical_input");
        initItem(builder, RecipeIngredientRole.INPUT, input, List.of(recipe.input())).setSlotName("empty_canister");
        initItem(builder, RecipeIngredientRole.OUTPUT, output, List.of(recipe.output())).setSlotName("filled_canister")
              .addRichTooltipCallback((slot, tooltip) -> tooltip.add(Component.translatable("jei.mekanismarmory.canister_fill")));
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, CanisterRecipeView recipe, IRecipeSlotsView slots, double mouseX, double mouseY) {
        if (arrow.isMouseOver(mouseX, mouseY)) {
            tooltip.add(Component.translatable("jei.mekanismarmory.canister_fill"));
        }
    }

    @Override
    public ResourceLocation getRegistryName(CanisterRecipeView recipe) {
        return recipe.id();
    }

    @Override
    public Codec<CanisterRecipeView> getCodec(ICodecHelper codecHelper, IRecipeManager recipeManager) {
        return CanisterRecipeView.CODEC;
    }
}
