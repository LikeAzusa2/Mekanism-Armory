package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockData;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.multiblock.SynthesisCoils;
import java.util.ArrayList;
import java.util.List;
import mekanism.client.gui.element.GuiElement;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiDynamicHorizontalRateBar;
import mekanism.client.gui.element.gauge.GaugeType;
import mekanism.client.gui.element.gauge.GuiChemicalGauge;
import mekanism.client.gui.element.gauge.GuiEnergyGauge;
import mekanism.client.gui.element.gauge.GuiGauge;
import mekanism.client.gui.element.progress.ProgressType;
import mekanism.client.recipe_viewer.jei.BaseRecipeCategory;
import mekanism.common.MekanismLang;
import mekanism.common.lib.Color;
import mekanism.common.lib.Color.ColorFunction;
import mekanism.common.tile.component.config.DataType;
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
import org.jetbrains.annotations.Nullable;

/** Native reactor/SPS status displays and chemical-infuser flow, with real JEI chemical ingredients. */
final class MultiblockRecipeCategory extends BaseRecipeCategory<MultiblockRecipeView> {
    private final List<GuiGauge<?>> inputs = new ArrayList<>();
    @Nullable
    private final GuiGauge<?> output;
    @Nullable
    private final GuiEnergyGauge energy;
    private final GuiDynamicHorizontalRateBar rateBar;
    @Nullable
    private final GuiInnerScreen screen;
    private final List<GuiElement> arrows = new ArrayList<>();
    @Nullable
    private MultiblockRecipeView currentRecipe;

    MultiblockRecipeCategory(IGuiHelper helper, RecipeType<MultiblockRecipeView> type, MegastructureKind kind, ItemStack icon) {
        super(helper, type, Component.translatable("jei.mekanismarmory.multiblock.category." + kind.id),
              helper.createDrawableIngredient(VanillaTypes.ITEM_STACK, icon), 0, 0, 196, 86);
        switch (kind) {
            case CORONA -> {
                inputs.add(chemicalGauge(DataType.INPUT, 6, 13));
                screen = addElement(new GuiInnerScreen(this, 27, 13, 142, 60, this::statusLines).spacing(1));
                output = null;
                energy = addElement(GuiEnergyGauge.getDummy(GaugeType.STANDARD.with(DataType.OUTPUT), this, 172, 13));
            }
            case FUSION -> {
                // The generator layout keeps fuels at the left and generated energy at the right.
                inputs.add(chemicalGauge(DataType.INPUT_1, 6, 13));
                inputs.add(chemicalGauge(DataType.INPUT_2, 26, 13));
                inputs.add(chemicalGauge(DataType.EXTRA, 46, 13));
                screen = addElement(new GuiInnerScreen(this, 66, 13, 102, 60, this::statusLines).spacing(1));
                output = null;
                energy = addElement(GuiEnergyGauge.getDummy(GaugeType.STANDARD.with(DataType.OUTPUT), this, 172, 13));
            }
            case SYNTHESIS -> {
                inputs.add(chemicalGauge(DataType.INPUT, 6, 13));
                screen = addElement(new GuiInnerScreen(this, 26, 13, 122, 60, this::statusLines));
                output = chemicalGauge(DataType.OUTPUT, 150, 13);
                energy = null;
            }
            case CONDENSER -> {
                // The host's chemical infuser points both input arrows toward the central product tank.
                inputs.add(chemicalGauge(DataType.INPUT_1, 25, 13));
                inputs.add(chemicalGauge(DataType.INPUT_2, 133, 13));
                output = chemicalGauge(DataType.OUTPUT, 79, 4);
                arrows.add(addSimpleProgress(ProgressType.SMALL_RIGHT, 47, 39));
                arrows.add(addSimpleProgress(ProgressType.SMALL_LEFT, 101, 39));
                screen = null;
                energy = null;
            }
            default -> throw new IllegalArgumentException("Unknown multiblock kind: " + kind);
        }
        rateBar = addElement(new GuiDynamicHorizontalRateBar(this, getBarProgressTimer(), 6, 75, 182,
              ColorFunction.scale(Color.rgbi(60, 45, 74), Color.rgbi(kind.color >> 16 & 255, kind.color >> 8 & 255, kind.color & 255))));
    }

    private GuiGauge<?> chemicalGauge(DataType role, int x, int y) {
        return addElement(GuiChemicalGauge.getDummy(GaugeType.STANDARD.with(role), this, x, y));
    }

    private List<Component> statusLines() {
        if (currentRecipe == null) {
            return List.of();
        }
        MultiblockRecipeView recipe = currentRecipe;
        if (recipe.kind == MegastructureKind.FUSION || recipe.kind == MegastructureKind.CORONA) {
            return List.of(MekanismLang.STATUS.translate(MekanismLang.ACTIVE),
                  Component.translatable("jei.mekanismarmory.multiblock.label." + recipe.name),
                  Component.translatable("jei.mekanismarmory.generation", EnergyDisplay.of(recipe.energyPerTick).getTextComponent()),
                  Component.translatable("jei.mekanismarmory.energy_output", EnergyDisplay.of(recipe.energy()).getTextComponent()),
                  MekanismLang.TICKS_REQUIRED.translate(recipe.ticks));
        }
        return List.of(Component.translatable("jei.mekanismarmory.multiblock.label.synthesis", SynthesisCoils.BASE_RATE * recipe.recipe.product().amount()),
              Component.translatable("jei.mekanismarmory.synthesis.boost", SynthesisCoils.PER_COIL * recipe.recipe.product().amount()),
              Component.translatable("jei.mekanismarmory.synthesis.full", SynthesisCoils.SLOTS, SynthesisCoils.FULL_BONUS * recipe.recipe.product().amount()),
              Component.translatable("jei.mekanismarmory.max_rate", SynthesisCoils.MAX_RATE * recipe.recipe.product().amount()));
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, MultiblockRecipeView recipe, IFocusGroup focuses) {
        var chemicals = recipe.inputs();
        for (int i = 0; i < chemicals.size(); i++) {
            initChemical(builder, RecipeIngredientRole.INPUT, inputs.get(i), List.of(chemicals.get(i)))
                  .setSlotName("chemical_input_" + i);
        }
        if (output != null) {
            initChemical(builder, RecipeIngredientRole.OUTPUT, output, List.of(recipe.output())).setSlotName("chemical_output");
        }
    }

    @Override
    public void draw(MultiblockRecipeView recipe, IRecipeSlotsView slots, GuiGraphics graphics, double mouseX, double mouseY) {
        // A category is shared between JEI pages; scope status and optional gauges to this draw.
        currentRecipe = recipe;
        boolean hasOptionalInput = recipe.kind == MegastructureKind.FUSION;
        if (hasOptionalInput) {
            inputs.get(2).visible = recipe.boosted;
        }
        try {
            super.draw(recipe, slots, graphics, mouseX, mouseY);
        } finally {
            currentRecipe = null;
            if (hasOptionalInput) {
                inputs.get(2).visible = true;
            }
        }
    }

    @Override
    protected void renderElements(MultiblockRecipeView recipe, IRecipeSlotsView slots, GuiGraphics graphics, int mouseX, int mouseY) {
        super.renderElements(recipe, slots, graphics, mouseX, mouseY);
        // Energy uses its native gauge, not a fabricated chemical or item ingredient.
        if (energy != null) {
            energy.renderContents(graphics);
        }
    }

    @Override
    public void getTooltip(ITooltipBuilder tooltip, MultiblockRecipeView recipe, IRecipeSlotsView slots, double mouseX, double mouseY) {
        boolean corona = recipe.kind == MegastructureKind.CORONA;
        boolean generates = recipe.kind == MegastructureKind.FUSION || corona;
        if (energy != null && energy.isMouseOver(mouseX, mouseY) || screen != null && screen.isMouseOverRecipeViewerArea(mouseX, mouseY)) {
            tooltip.add(Component.translatable("jei.mekanismarmory." + (generates ? "generation" : "energy"),
                  EnergyDisplay.of(recipe.energyPerTick).getTextComponent()));
            tooltip.add(Component.translatable("jei.mekanismarmory." + (generates ? "energy_output" : "energy"),
                  EnergyDisplay.of(recipe.energy()).getTextComponent()));
            if (generates) {
                int ticks = corona ? ArmoryMultiblockData.CORONA_IGNITION_TICKS : 200;
                long cost = corona ? ArmoryMultiblockData.CORONA_IGNITION_ENERGY : ArmoryMultiblockData.IGNITION_ENERGY;
                tooltip.add(Component.translatable("jei.mekanismarmory.ignition_time", ticks));
                tooltip.add(Component.translatable("jei.mekanismarmory.ignition_energy",
                      EnergyDisplay.of(cost * ticks).getTextComponent()));
            } else if (recipe.kind == MegastructureKind.SYNTHESIS) {
                tooltip.add(Component.translatable("jei.mekanismarmory.max_rate", SynthesisCoils.MAX_RATE * recipe.recipe.product().amount()));
                tooltip.add(Component.translatable("jei.mekanismarmory.max_consumption",
                      EnergyDisplay.of(recipe.energyPerTick * SynthesisCoils.MAX_RATE).getTextComponent()));
            }
        }
        if (rateBar.isMouseOver(mouseX, mouseY) || arrows.stream().anyMatch(arrow -> arrow.isMouseOver(mouseX, mouseY))) {
            tooltip.add(MekanismLang.TICKS_REQUIRED.translate(recipe.ticks));
            tooltip.add(Component.translatable("jei.mekanismarmory.dimensions", recipe.kind.sizeX, recipe.kind.sizeY, recipe.kind.sizeZ));
            if (!generates) {
                tooltip.add(Component.translatable("jei.mekanismarmory.consumption",
                      EnergyDisplay.of(recipe.energyPerTick).getTextComponent()));
                tooltip.add(Component.translatable("jei.mekanismarmory.energy", EnergyDisplay.of(recipe.energy()).getTextComponent()));
            }
            if (recipe.kind == MegastructureKind.CONDENSER) {
                tooltip.add(Component.translatable("jei.mekanismarmory.lunar_rate",
                      recipe.recipe.lunarTicks(), ArmoryMultiblockData.LUNAR_MAX_PARALLEL));
            }
        }
    }

    @Override
    public ResourceLocation getRegistryName(MultiblockRecipeView recipe) {
        return recipe.id();
    }

    @Override
    public Codec<MultiblockRecipeView> getCodec(ICodecHelper codecHelper, IRecipeManager recipeManager) {
        return MultiblockRecipeView.codec(() -> {
            var level = net.minecraft.client.Minecraft.getInstance().level;
            return level == null ? List.of() : MultiblockRecipeView.from(
                  dev.likeazusa2.mekanismarmory.common.recipe.StationRecipes.get(level.getRecipeManager()));
        });
    }
}
