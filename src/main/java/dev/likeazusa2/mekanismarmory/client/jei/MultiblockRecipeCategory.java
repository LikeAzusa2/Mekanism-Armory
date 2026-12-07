package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import java.util.ArrayList;
import java.util.List;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiDynamicHorizontalRateBar;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.gauge.GaugeType;
import mekanism.client.gui.element.gauge.GuiChemicalGauge;
import mekanism.client.gui.element.gauge.GuiGauge;
import mekanism.client.recipe_viewer.RecipeViewerUtils;
import mekanism.client.recipe_viewer.jei.BaseRecipeCategory;
import mekanism.common.lib.Color;
import mekanism.common.lib.Color.ColorFunction;
import mekanism.common.util.text.EnergyDisplay;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.ITooltipBuilder;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.ICodecHelper;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** Follows the native SPS recipe page: chemical gauges, inset status panel and rate bar. */
final class MultiblockRecipeCategory extends BaseRecipeCategory<MultiblockRecipeView> {
    private final List<GuiGauge<?>> inputs = new ArrayList<>();
    private final GuiGauge<?> output;
    private final int panelX;

    MultiblockRecipeCategory(IGuiHelper helper, RecipeType<MultiblockRecipeView> type, MegastructureKind kind, ItemStack icon) {
        super(helper, type, Component.translatable("multiblock.mekanismarmory.name." + kind.id),
              helper.createDrawableIngredient(VanillaTypes.ITEM_STACK, icon), 0, 0, 184, 124);
        int inputCount = kind == MegastructureKind.FUSION ? 3 : kind == MegastructureKind.CONDENSER ? 2 : 1;
        for (int i = 0; i < inputCount; i++) {
            inputs.add(addElement(GuiChemicalGauge.getDummy(GaugeType.STANDARD, this, 6 + 20 * i, 12)));
        }
        panelX = 8 + inputCount * 20;
        addElement(new GuiInnerScreen(this, panelX, 12, 164 - panelX, 60));
        if (kind == MegastructureKind.FUSION) {
            output = null;
            addElement(new GuiVerticalPowerBar(this, RecipeViewerUtils.FULL_BAR, 170, 12));
        } else {
            output = addElement(GuiChemicalGauge.getDummy(GaugeType.STANDARD, this, 166, 12));
        }
        addElement(new GuiDynamicHorizontalRateBar(this, getBarProgressTimer(), 6, 77, 176,
              ColorFunction.scale(Color.rgbi(60, 45, 74), Color.rgbi(kind.color >> 16 & 255, kind.color >> 8 & 255, kind.color & 255))));
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, MultiblockRecipeView recipe, IFocusGroup focuses) {
        var chemicals = recipe.inputs();
        for (int i = 0; i < chemicals.size(); i++) {
            initChemical(builder, RecipeIngredientRole.INPUT, inputs.get(i), List.of(chemicals.get(i)));
        }
        if (output != null) {
            initChemical(builder, RecipeIngredientRole.OUTPUT, output, List.of(recipe.output()));
        }
    }

    @Override
    protected void renderElements(MultiblockRecipeView recipe, IRecipeSlotsView slots, GuiGraphics graphics, int mouseX, int mouseY) {
        super.renderElements(recipe, slots, graphics, mouseX, mouseY);
        boolean generates = recipe.kind == MegastructureKind.FUSION;
        int width = 156 - panelX;
        drawLine(graphics, Component.translatable("jei.mekanismarmory." + (generates ? "generation" : "consumption"),
              EnergyDisplay.of(recipe.energyPerTick).getTextComponent()), panelX + 4, 18, width, 0xD4D4D4);
        drawLine(graphics, Component.translatable("jei.mekanismarmory." + (generates ? "energy_output" : "energy"),
              EnergyDisplay.of(recipe.energy()).getTextComponent()), panelX + 4, 32, width, 0xD4D4D4);
        drawLine(graphics, Component.translatable("jei.mekanismarmory.duration", recipe.ticks), panelX + 4, 46, width, 0xD4D4D4);
        drawLine(graphics, Component.translatable("jei.mekanismarmory.dimensions", recipe.kind.sizeX, recipe.kind.sizeY, recipe.kind.sizeZ),
              6, 91, 176, 0x404040);
        drawLine(graphics, Component.translatable("jei.mekanismarmory.multiblock.label." + recipe.name), 6, 106, 176, 0x404040);
    }

    private void drawLine(GuiGraphics graphics, Component text, int x, int y, int width, int color) {
        float scale = Math.min(1, width / (float) Math.max(1, font().width(text)));
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale(scale, scale, 1);
        graphics.drawString(font(), text, 0, 0, color, false);
        graphics.pose().popPose();
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, MultiblockRecipeView recipe, IRecipeSlotsView slots, double mouseX, double mouseY) {
        if ((mouseX >= panelX && mouseX <= 164) || mouseY >= 77) {
            tooltip.add(Component.translatable("jei.mekanismarmory.multiblock." + recipe.name));
        }
    }

    @Override
    public ResourceLocation getRegistryName(MultiblockRecipeView recipe) {
        return recipe.id();
    }

    @Override
    public Codec<MultiblockRecipeView> getCodec(ICodecHelper codecHelper, IRecipeManager recipeManager) {
        return MultiblockRecipeView.CODEC;
    }
}
