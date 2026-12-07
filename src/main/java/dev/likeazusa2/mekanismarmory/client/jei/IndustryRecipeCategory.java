package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMachine;
import java.util.ArrayList;
import java.util.List;
import mekanism.client.gui.element.GuiUpArrow;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.progress.ProgressType;
import mekanism.client.gui.element.slot.GuiSlot;
import mekanism.client.gui.element.slot.SlotType;
import mekanism.client.recipe_viewer.RecipeViewerUtils;
import mekanism.client.recipe_viewer.jei.BaseRecipeCategory;
import mekanism.common.inventory.container.slot.SlotOverlay;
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

/** The host's actual slots, progress arrow, power bar and inner-screen textures. */
final class IndustryRecipeCategory extends BaseRecipeCategory<IndustryRecipeView> {
    private final List<GuiSlot> inputs = new ArrayList<>();
    private final List<GuiSlot> outputs = new ArrayList<>();

    IndustryRecipeCategory(IGuiHelper helper, RecipeType<IndustryRecipeView> type, ArmoryIndustryMachine machine, ItemStack icon) {
        super(helper, type, icon.getHoverName(), helper.createDrawableIngredient(VanillaTypes.ITEM_STACK, icon), 0, 0, 176, 110);
        if (machine == ArmoryIndustryMachine.PRECISION) {
            inputs.add(addSlot(SlotType.INPUT, 64, 17));
            outputs.add(addSlot(SlotType.OUTPUT, 116, 35));
            addSlot(SlotType.POWER, 64, 53).with(SlotOverlay.POWER);
            addElement(new GuiUpArrow(this, 68, 38));
        } else {
            for (int row = 0; row < 2; row++) {
                for (int column = 0; column < 3; column++) {
                    inputs.add(addSlot(SlotType.INPUT, 12 + column * 24, 17 + row * 24));
                }
            }
            outputs.add(addSlot(SlotType.OUTPUT, 120, 35));
            outputs.add(addSlot(SlotType.OUTPUT, 144, 35));
        }
        addSimpleProgress(ProgressType.BAR, 87, 38);
        addElement(new GuiVerticalPowerBar(this, RecipeViewerUtils.FULL_BAR, 164, 8));
        addElement(new GuiInnerScreen(this, 8, 76, 160, 31));
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, IndustryRecipeView recipe, IFocusGroup focuses) {
        for (int i = 0; i < recipe.inputs().size(); i++) {
            initItem(builder, RecipeIngredientRole.INPUT, inputs.get(i), recipe.inputs().get(i));
        }
        for (int i = 0; i < recipe.outputs().size(); i++) {
            initItem(builder, RecipeIngredientRole.OUTPUT, outputs.get(i), List.of(recipe.outputs().get(i)));
        }
    }

    @Override
    protected void renderElements(IndustryRecipeView recipe, IRecipeSlotsView slots, GuiGraphics graphics, int mouseX, int mouseY) {
        super.renderElements(recipe, slots, graphics, mouseX, mouseY);
        drawLine(graphics, Component.translatable("jei.mekanismarmory.duration", recipe.ticks()), 12, 80, 152, 0xD4D4D4);
        drawLine(graphics, Component.translatable("jei.mekanismarmory.energy", EnergyDisplay.of(recipe.energy()).getTextComponent()),
              12, 94, 152, 0xD4D4D4);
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
    public void getTooltip(ITooltipBuilder tooltip, IndustryRecipeView recipe, IRecipeSlotsView slots, double mouseX, double mouseY) {
        if (mouseY >= 76 || mouseX >= 163 || (mouseX >= 87 && mouseX <= 112 && mouseY >= 38 && mouseY <= 47)) {
            tooltip.add(Component.translatable("jei.mekanismarmory.duration", recipe.ticks()));
            tooltip.add(Component.translatable("jei.mekanismarmory.energy", EnergyDisplay.of(recipe.energy()).getTextComponent()));
            tooltip.add(Component.translatable("jei.mekanismarmory.consumption", EnergyDisplay.of(recipe.machine().energyPerTick).getTextComponent()));
            tooltip.add(Component.translatable("jei.mekanismarmory.base_values"));
            if (!recipe.operation().equals("processing")) {
                tooltip.add(Component.translatable("jei.mekanismarmory.magazine." + recipe.operation()));
            }
        }
    }

    @Override
    public ResourceLocation getRegistryName(IndustryRecipeView recipe) {
        return recipe.id();
    }

    @Override
    public Codec<IndustryRecipeView> getCodec(ICodecHelper codecHelper, IRecipeManager recipeManager) {
        return IndustryRecipeView.CODEC;
    }
}
