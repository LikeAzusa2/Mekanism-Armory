package dev.likeazusa2.mekanismarmory.client.jei;

import dev.likeazusa2.mekanismarmory.client.machine.GuiArmoryIndustry;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMenu;
import dev.likeazusa2.mekanismarmory.common.machine.IndustrySupply;
import dev.likeazusa2.mekanismarmory.common.network.IndustryProgramPayload.Action;
import java.util.Optional;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import org.jetbrains.annotations.Nullable;

/** Same server-verified supply action as the machine. Magazine examples never pick a player's magazine. */
record IndustryTransferHandler(MenuType<ArmoryIndustryMenu> menuType, RecipeType<IndustryRecipeView> recipeType,
      IRecipeTransferHandlerHelper helper) implements IRecipeTransferHandler<ArmoryIndustryMenu, IndustryRecipeView> {
    @Override public Class<ArmoryIndustryMenu> getContainerClass() {
        return ArmoryIndustryMenu.class;
    }

    @Override public Optional<MenuType<ArmoryIndustryMenu>> getMenuType() {
        return Optional.of(menuType);
    }

    @Override public RecipeType<IndustryRecipeView> getRecipeType() {
        return recipeType;
    }

    @Override
    public @Nullable IRecipeTransferError transferRecipe(ArmoryIndustryMenu menu, IndustryRecipeView recipe, IRecipeSlotsView slots,
          Player player, boolean maxTransfer, boolean doTransfer) {
        if (!recipe.operation().equals("processing") || menu.getTileEntity().machine() != recipe.machine()) {
            return helper.createInternalError();
        }
        var result = menu.previewSupply(recipe.id());
        if (result != IndustrySupply.Result.READY) {
            return helper.createUserErrorWithTooltip(Component.translatable(result.key()));
        }
        if (doTransfer) GuiArmoryIndustry.send(menu, recipe.id(), maxTransfer ? Action.BULK : Action.SUPPLY);
        return null;
    }
}
