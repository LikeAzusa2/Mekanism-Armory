package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMenu;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryTile;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryMagazineOperations;
import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import java.util.List;
import java.util.ArrayList;
import java.util.function.Supplier;
import mekanism.client.gui.GuiConfigurableTile;
import mekanism.client.gui.element.GuiElement;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.progress.GuiProgress;
import mekanism.client.gui.element.progress.ProgressType;
import mekanism.client.gui.element.tab.GuiEnergyTab;
import mekanism.client.gui.tooltip.TooltipUtils;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Native Mek widgets, slots and side/upgrade/redstone windows, with counted operation previews. */
public final class GuiArmoryIndustry extends GuiConfigurableTile<ArmoryIndustryTile, ArmoryIndustryMenu> {
    public GuiArmoryIndustry(ArmoryIndustryMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        dynamicSlots = true;
        imageHeight += 78;
        inventoryLabelY += 78;
    }

    @Override
    protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new MekanismButton(this, 8, 22, 18, 18, Component.literal("‹"), (element, x, y) -> choose(0)))
              .setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.mekanismarmory.industry.previous")));
        addRenderableWidget(new MekanismButton(this, 145, 22, 18, 18, Component.literal("›"), (element, x, y) -> choose(1)))
              .setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("gui.mekanismarmory.industry.next")));
        addRenderableWidget(new GuiInnerScreen(this, 28, 22, 115, 18, () -> List.of(programName()))
              .padding(3).textScale(0.8F).tooltip(this::programTooltip));
        addRenderableWidget(new GuiVerticalPowerBar(this, tile.getEnergyContainer(), 164, 48));
        addRenderableWidget(new GuiEnergyTab(this, tile.getEnergyContainer(), tile::getActive));
        addRenderableWidget(new GuiProgress(tile::scaledProgress, ProgressType.BAR, this, 87, 67));
        addRenderableWidget(new GuiInnerScreen(this, 34, 89, 126, 26, () -> List.of(
              Component.translatable(tile.status().key()), tile.requiredTicks() == 0
                    ? Component.translatable("gui.mekanismarmory.industry.awaiting_plan")
                    : Component.translatable("gui.mekanismarmory.industry.progress", tile.progress(), tile.requiredTicks()))));
        for (int i = 0; i < tile.machine().inputs; i++) {
            int index = i;
            addPreviewTooltip(10 + 24 * i, 132, () -> {
                ArmoryIndustryRecipe recipe = tile.selectedRecipe();
                if (recipe == null || index >= recipe.inputs().size()) return ItemStack.EMPTY;
                var ingredient = recipe.inputs().get(index);
                ItemStack[] examples = ingredient.getItems();
                return examples.length == 0 ? ItemStack.EMPTY : examples[0].copyWithCount(ingredient.count());
            });
        }
        addPreviewTooltip(132, 132, () -> tile.selectedRecipe() == null ? ItemStack.EMPTY : tile.selectedRecipe().result());
        for (int i = 0; i < 2; i++) {
            int index = i;
            addPreviewTooltip(118 + 24 * i, 132, () -> {
                var planned = ArmoryMagazineOperations.plan(tile.program(), tile.inputSlots());
                return planned == null ? ItemStack.EMPTY : planned.outputs().get(index);
            });
        }
    }

    private List<Component> programTooltip() {
        List<Component> lines = new ArrayList<>();
        lines.add(programName());
        ArmoryIndustryRecipe recipe = tile.selectedRecipe();
        var planned = ArmoryMagazineOperations.plan(tile.program(), tile.inputSlots());
        int ticks = recipe == null ? (planned == null ? 0 : planned.ticks()) : recipe.ticks();
        if (ticks > 0) {
            lines.add(Component.translatable("gui.mekanismarmory.industry.base_duration", ticks));
            lines.add(Component.translatable("gui.mekanismarmory.industry.base_energy", ticks * tile.machine().energyPerTick));
        }
        if (recipe == null) {
            lines.add(Component.translatable(tile.program().equals(ArmoryMagazineOperations.UNLOAD)
                  ? "gui.mekanismarmory.industry.unload_hint" : "gui.mekanismarmory.industry.fill_hint"));
        }
        return lines;
    }

    /** Native tooltip ownership respects Mek windows; the existing preview remains non-interactive. */
    private void addPreviewTooltip(int x, int y, Supplier<ItemStack> item) {
        addRenderableWidget(new GuiElement(this, x, y, 16, 16) {
            private ItemStack previous = ItemStack.EMPTY;

            @Override
            public void updateTooltip(int mouseX, int mouseY) {
                ItemStack stack = item.get();
                if (!ItemStack.matches(previous, stack)) {
                    previous = stack.copy();
                    if (stack.isEmpty()) {
                        clearTooltip();
                    } else {
                        List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(minecraft, stack));
                        lines.add(Component.translatable("gui.mekanismarmory.industry.quantity", stack.getCount()));
                        setTooltip(TooltipUtils.create(lines));
                    }
                }
            }
        });
    }

    private boolean choose(int button) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
            return true;
        }
        return false;
    }

    private Component programName() {
        if (tile.program().equals(ArmoryMagazineOperations.FILL)) {
            return Component.translatable("gui.mekanismarmory.industry.fill");
        }
        if (tile.program().equals(ArmoryMagazineOperations.UNLOAD)) {
            return Component.translatable("gui.mekanismarmory.industry.unload");
        }
        ArmoryIndustryRecipe recipe = tile.selectedRecipe();
        return recipe == null ? Component.translatable("gui.mekanismarmory.industry.no_recipe") : recipe.result().getHoverName();
    }

    @Override
    protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        renderTitleText(graphics);
        renderInventoryText(graphics);
        graphics.drawString(font, Component.translatable("gui.mekanismarmory.industry.materials"), 8, 119, titleTextColor(), false);
        ArmoryIndustryRecipe recipe = tile.selectedRecipe();
        if (recipe != null) {
            int x = 10;
            for (var ingredient : recipe.inputs()) {
                ItemStack[] examples = ingredient.getItems();
                if (examples.length > 0) {
                    drawPreview(graphics, examples[0].copyWithCount(ingredient.count()), x, 132);
                }
                x += 24;
            }
            graphics.drawString(font, Component.literal("→"), 109, 137, titleTextColor(), false);
            drawPreview(graphics, recipe.result(), 132, 132);
        } else {
            var planned = ArmoryMagazineOperations.plan(tile.program(), tile.inputSlots());
            if (planned == null) {
                Component hint = Component.translatable(tile.program().equals(ArmoryMagazineOperations.UNLOAD)
                      ? "gui.mekanismarmory.industry.unload_hint" : "gui.mekanismarmory.industry.fill_hint");
                graphics.pose().pushPose();
                graphics.pose().scale(0.7F, 0.7F, 1);
                graphics.drawWordWrap(font, hint, 12, 188, 221, titleTextColor());
                graphics.pose().popPose();
            } else {
                int rounds = tile.program().equals(ArmoryMagazineOperations.UNLOAD) ? planned.outputs().get(1).getCount()
                      : planned.ingredients().stream().filter(stack -> !(stack.getItem() instanceof dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem)
                            && !(stack.getItem() instanceof dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem)).mapToInt(ItemStack::getCount).sum();
                graphics.drawString(font, Component.translatable("gui.mekanismarmory.industry.round_count", rounds), 10, 136, titleTextColor(), false);
                drawPreview(graphics, planned.outputs().get(0), 118, 132);
                if (!planned.outputs().get(1).isEmpty()) {
                    drawPreview(graphics, planned.outputs().get(1), 142, 132);
                }
            }
        }
        super.drawForegroundText(graphics, mouseX, mouseY);
    }

    private void drawPreview(GuiGraphics graphics, ItemStack stack, int x, int y) {
        graphics.renderFakeItem(stack, x, y);
        graphics.renderItemDecorations(font, stack, x, y);
    }
}
