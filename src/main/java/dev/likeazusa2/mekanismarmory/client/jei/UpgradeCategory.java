package dev.likeazusa2.mekanismarmory.client.jei;

import com.mojang.serialization.Codec;
import java.util.List;
import mekanism.client.gui.element.slot.GuiSlot;
import mekanism.client.gui.element.slot.SlotType;
import mekanism.client.recipe_viewer.jei.BaseRecipeCategory;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.placement.HorizontalAlignment;
import mezz.jei.api.gui.placement.VerticalAlignment;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.helpers.ICodecHelper;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import mezz.jei.api.recipe.RecipeType;

final class UpgradeCategory<T extends UpgradeCategory.View> extends BaseRecipeCategory<T> {
    interface View {
        Item previous();
        Item installer();
        Item output();
        ResourceLocation id();
    }

    private final Codec<T> codec;
    private final String info;
    private final GuiSlot previous;
    private final GuiSlot installer;
    private final GuiSlot output;
    private final IDrawable arrow;
    private final IDrawable plus;

    UpgradeCategory(IGuiHelper helper, RecipeType<T> type, Codec<T> codec, T example) {
        super(helper, type, Component.translatable("jei.mekanismarmory." + type.getUid().getPath()),
              helper.createDrawableIngredient(VanillaTypes.ITEM_STACK, new ItemStack(example.installer())), 0, 0, 160, 48);
        this.codec = codec;
        info = "jei.mekanismarmory.info." + type.getUid().getPath();
        previous = addSlot(SlotType.INPUT, 24, 4);
        installer = addSlot(SlotType.INPUT, 60, 4);
        arrow = helper.getRecipeArrow();
        plus = helper.getRecipePlusSign();
        output = addSlot(SlotType.OUTPUT, 118, 4);
    }

    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, T recipe, IFocusGroup focuses) {
        initItem(builder, RecipeIngredientRole.INPUT, previous, List.of(new ItemStack(recipe.previous())));
        initItem(builder, RecipeIngredientRole.INPUT, installer, List.of(new ItemStack(recipe.installer())));
        initItem(builder, RecipeIngredientRole.OUTPUT, output, List.of(new ItemStack(recipe.output())));
    }

    @Override
    public void createRecipeExtras(IRecipeExtrasBuilder builder, T recipe, IFocusGroup focuses) {
        builder.addDrawable(plus, 51 - plus.getWidth() / 2, 13 - plus.getHeight() / 2);
        builder.addDrawable(arrow, 98 - arrow.getWidth() / 2, 13 - arrow.getHeight() / 2);
        builder.addText(Component.translatable(info), 158, 21)
              .setPosition(1, 25).setTextAlignment(HorizontalAlignment.CENTER).setTextAlignment(VerticalAlignment.CENTER).setColor(0xFF404040);
    }

    @Override
    public ResourceLocation getRegistryName(T recipe) {
        return recipe.id();
    }

    @Override
    public Codec<T> getCodec(ICodecHelper codecHelper, IRecipeManager recipeManager) {
        return codec;
    }
}
