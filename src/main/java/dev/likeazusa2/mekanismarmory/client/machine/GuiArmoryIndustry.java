package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMenu;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryTile;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryMagazineOperations;
import dev.likeazusa2.mekanismarmory.common.machine.IndustrySupply;
import dev.likeazusa2.mekanismarmory.common.network.IndustryProgramPayload;
import dev.likeazusa2.mekanismarmory.common.network.IndustryProgramPayload.Action;
import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import dev.likeazusa2.mekanismarmory.common.recipe.IndustryMaterials;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import mekanism.client.gui.GuiConfigurableTile;
import mekanism.client.gui.element.GuiElement;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.button.MekanismImageButton;
import mekanism.client.gui.element.progress.GuiProgress;
import mekanism.client.gui.element.progress.ProgressType;
import mekanism.client.gui.element.tab.GuiEnergyTab;
import mekanism.client.gui.element.window.GuiConfirmationDialog;
import mekanism.client.gui.tooltip.TooltipUtils;
import mekanism.common.util.MekanismUtils;
import mekanism.common.util.text.EnergyDisplay;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/** Native Mek controls with a program picker and counted operation previews. */
public final class GuiArmoryIndustry extends GuiConfigurableTile<ArmoryIndustryTile, ArmoryIndustryMenu> {
    public static final int PROGRESS_X = 87, PROGRESS_Y = 64;
    private static final ResourceLocation DOWN = MekanismUtils.getResource(MekanismUtils.ResourceType.GUI, "down_arrow.png");
    private MekanismButton single;
    private MekanismButton bulk;
    private final ItemStack[] materials = new ItemStack[6];
    private IndustryMaterials counts;
    private long lastTick = Long.MIN_VALUE;
    private ArmoryIndustryRecipe lastRecipe;
    private ArmoryIndustryRecipe hoveredRecipe;
    private long hoverTick;
    private IndustrySupply.Result hoveredSupply;
    private IndustrySupply.Result supply = IndustrySupply.Result.MISSING;

    public GuiArmoryIndustry(ArmoryIndustryMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        dynamicSlots = true;
        imageHeight += 78;
        inventoryLabelY += 78;
    }

    static MutableComponent text(String key, Object... args) {
        return Component.translatable("gui.mekanismarmory.industry." + key, args);
    }

    @Override
    protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new MekanismButton(this, 8, 22, 18, 18, Component.literal("‹"), (e, x, y) -> cycle(-1)))
              .setTooltip(Tooltip.create(text("previous")));
        addRenderableWidget(new MekanismButton(this, 145, 22, 18, 18, Component.literal("›"), (e, x, y) -> cycle(1)))
              .setTooltip(Tooltip.create(text("next")));
        addRenderableWidget(new GuiInnerScreen(this, 28, 22, 115, 18, () -> List.of(programName(tile.program()))) {
            @Override protected int getMaxTextWidth(int row) { return getWidth() - 12; }

            @Override public void renderForeground(GuiGraphics graphics, int mouseX, int mouseY) {
                super.renderForeground(graphics, mouseX, mouseY);
                graphics.blit(DOWN, relativeX + 103, relativeY + 5, 0, 0, 8, 9, 8, 9);
            }

            @Override public void onClick(double x, double y, int button) {
                addWindow(new GuiIndustryPrograms(GuiArmoryIndustry.this));
            }
        }.padding(4).tooltip(() -> programTooltip(tile.program(), false)));
        addRenderableWidget(new GuiVerticalPowerBar(this, tile.getEnergyContainer(), 164, 48));
        addRenderableWidget(new GuiEnergyTab(this, tile.getEnergyContainer(), tile::getActive));
        addRenderableWidget(new GuiProgress(tile::scaledProgress, ProgressType.BAR, this, PROGRESS_X, PROGRESS_Y));
        addRenderableWidget(new GuiInnerScreen(this, 34, 89, 126, 26, () -> List.of(
              Component.translatable(tile.status().key()), tile.requiredTicks() == 0
                    ? text(tile.magazineProgram() ? "awaiting_plan" : "no_recipe")
                    : text("progress", tile.progress(), tile.requiredTicks()))));
        single = addSupplyButton(134, false);
        bulk = addSupplyButton(152, true);
        for (int i = 0; i < tile.machine().inputs; i++) {
            int index = i;
            addPreviewTooltip(8 + 17 * i, () -> counts == null ? ItemStack.EMPTY : materials[index], i);
        }
        addPreviewTooltip(113, () -> lastRecipe == null ? ItemStack.EMPTY : lastRecipe.result(), -1);
        for (int i = 0; i < tile.machine().outputs; i++) {
            int index = i;
            addPreviewTooltip(126 + 24 * i, () -> tile.magazineProgram() ? tile.plannedOutput(index) : ItemStack.EMPTY, -1);
        }
    }

    private MekanismButton addSupplyButton(int x, boolean all) {
        return addRenderableWidget(new MekanismImageButton(this, x, 132, 16, 16, 16, 16,
              getButtonLocation(all ? "craft_available" : "craft_single"), (e, mx, my) -> {
                  if (supply != IndustrySupply.Result.READY) return false;
                  send(menu, tile.program(), all ? Action.BULK : Action.SUPPLY);
                  return true;
              }, null) {
            @Override public void updateTooltip(int mouseX, int mouseY) {
                setTooltip(TooltipUtils.create(List.of(text(all ? "supply.bulk" : "supply.single"),
                      Component.translatable(supply.key()).withStyle(supply == IndustrySupply.Result.READY
                            ? ChatFormatting.GREEN : ChatFormatting.RED), text("supply.hint").withStyle(ChatFormatting.GRAY))));
            }
        });
    }

    public static void send(ArmoryIndustryMenu menu, ResourceLocation target, Action action) {
        PacketDistributor.sendToServer(new IndustryProgramPayload(menu.containerId, menu.getTileEntity().program(), target, action));
    }

    private boolean cycle(int direction) {
        List<ResourceLocation> choices = tile.programs();
        if (choices.isEmpty()) return false;
        int current = choices.indexOf(tile.program());
        select(choices.get(current < 0 ? 0 : Math.floorMod(current + direction, choices.size())));
        return true;
    }

    void select(ResourceLocation target) {
        ResourceLocation expected = tile.program();
        if (target.equals(expected)) return;
        if (tile.progress() == 0) {
            send(menu, target, Action.SELECT);
        } else {
            GuiConfirmationDialog.show(this, text("confirm", programName(target)),
                  () -> PacketDistributor.sendToServer(new IndustryProgramPayload(menu.containerId, expected, target, Action.CONFIRM)),
                  GuiConfirmationDialog.DialogType.DANGER);
        }
    }

    Component programName(ResourceLocation program) {
        if (program.equals(ArmoryMagazineOperations.FILL)) return text("fill");
        if (program.equals(ArmoryMagazineOperations.UNLOAD)) return text("unload");
        ArmoryIndustryRecipe recipe = tile.recipe(program);
        return recipe == null ? text("no_recipe") : recipe.result().getHoverName();
    }

    List<Component> programTooltip(ResourceLocation program, boolean picker) {
        List<Component> lines = new ArrayList<>();
        lines.add(programName(program));
        ArmoryIndustryRecipe recipe = tile.recipe(program);
        int ticks = recipe != null ? recipe.ticks() : tile.program().equals(program) ? tile.plannedBaseTicks() : 0;
        if (picker && recipe != null) {
            IndustryMaterials available = new IndustryMaterials(recipe.inputs(), tile.inputView(), 1).match(tile.machine().inputs);
            for (int i = 0; i < recipe.inputs().size(); i++) {
                var ingredient = recipe.inputs().get(i);
                ItemStack example = example(ingredient);
                lines.add(text("input_count", ingredient.count() - available.missing(i), ingredient.count(), example.getHoverName())
                      .withStyle(available.missing(i) == 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY));
            }
            if (!available.complete()) {
                long now = minecraft.level.getGameTime();
                if (hoverTick != now || hoveredRecipe != recipe) {
                    hoveredRecipe = recipe;
                    hoverTick = now;
                    hoveredSupply = menu.previewSupply(program);
                }
                if (hoveredSupply == IndustrySupply.Result.READY || hoveredSupply == IndustrySupply.Result.NO_ROOM) {
                    lines.add(Component.translatable(hoveredSupply.key()).withStyle(
                          hoveredSupply == IndustrySupply.Result.READY ? ChatFormatting.GREEN : ChatFormatting.RED));
                }
            }
        }
        if (ticks > 0) {
            lines.add(text("base_duration", ticks).withStyle(ChatFormatting.GRAY));
            lines.add(text("base_energy", EnergyDisplay.of(ticks * tile.machine().energyPerTick).getTextComponent())
                  .withStyle(ChatFormatting.GRAY));
        }
        if (program.equals(ArmoryMagazineOperations.FILL) || program.equals(ArmoryMagazineOperations.UNLOAD)) {
            lines.add(text(program.equals(ArmoryMagazineOperations.UNLOAD) ? "unload_hint" : "fill_hint").withStyle(ChatFormatting.GRAY));
        }
        if (!picker) lines.add(text("choose").withStyle(ChatFormatting.AQUA));
        else if (program.equals(tile.program())) lines.add(text("selected").withStyle(ChatFormatting.GREEN));
        return lines;
    }

    private ItemStack example(net.neoforged.neoforge.common.crafting.SizedIngredient ingredient) {
        var inputs = tile.inputView();
        for (int i = 0; i < inputs.size(); i++) {
            ItemStack stack = inputs.getItem(i);
            if (ingredient.ingredient().test(stack)) return stack.copyWithCount(ingredient.count());
        }
        ItemStack[] examples = ingredient.getItems();
        return examples.length == 0 ? ItemStack.EMPTY
              : examples[Math.floorMod(minecraft.level.getGameTime() / 30, examples.length)].copyWithCount(ingredient.count());
    }

    private void addPreviewTooltip(int x, Supplier<ItemStack> item, int index) {
        addRenderableWidget(new GuiElement(this, x, 132, 16, 16) {
            @Override public boolean isMouseOver(double mouseX, double mouseY) {
                if (!super.isMouseOver(mouseX, mouseY)) return false;
                ItemStack stack = item.get();
                return stack != null && !stack.isEmpty();
            }

            @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
                return false;
            }

            @Override public void updateTooltip(int mouseX, int mouseY) {
                ItemStack stack = item.get();
                if (stack == null || stack.isEmpty()) {
                    clearTooltip();
                    return;
                }
                List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(minecraft, stack));
                lines.add(text("quantity", stack.getCount()));
                if (index >= 0 && counts != null) {
                    int missing = counts.missing(index);
                    lines.add(missing == 0 ? text("available").withStyle(ChatFormatting.GREEN)
                          : text("missing", missing).withStyle(ChatFormatting.RED));
                }
                setTooltip(TooltipUtils.create(lines));
            }
        });
    }

    private void refreshMaterials() {
        ArmoryIndustryRecipe recipe = tile.selectedRecipe();
        long tick = minecraft.level.getGameTime();
        single.visible = bulk.visible = recipe != null;
        if (tick == lastTick && recipe == lastRecipe) return;
        lastTick = tick;
        lastRecipe = recipe;
        counts = null;
        if (recipe != null) {
            counts = new IndustryMaterials(recipe.inputs(), tile.inputView(), 1).match(tile.machine().inputs);
            for (int i = 0; i < materials.length; i++) {
                materials[i] = i < recipe.inputs().size() ? example(recipe.inputs().get(i)) : ItemStack.EMPTY;
            }
            supply = menu.previewSupply(tile.program());
        }
    }

    @Override
    protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        renderTitleText(graphics);
        renderInventoryText(graphics);
        refreshMaterials();
        graphics.drawString(font, text("materials"), 8, 119, titleTextColor(), false);
        if (lastRecipe != null) {
            for (int i = 0; i < lastRecipe.inputs().size(); i++) {
                int x = 8 + 17 * i;
                drawPreview(graphics, materials[i], x);
                graphics.fill(x + 1, 148, x + 15, 149, counts.missing(i) == 0 ? 0xFF228140 : 0xFFAB4038);
            }
            if (lastRecipe.inputs().size() < 6) graphics.drawString(font, "→", 96, 137, titleTextColor(), false);
            drawPreview(graphics, lastRecipe.result(), 113);
        } else if (tile.magazineProgram()) {
            boolean unload = tile.program().equals(ArmoryMagazineOperations.UNLOAD);
            if (tile.plannedBaseTicks() == 0) {
                graphics.drawString(font, text(unload ? "insert_loaded" : "insert_empty"), 8, 136, titleTextColor(), false);
            } else {
                int rounds = ArmoryMagazineOperations.plannedRounds(tile.plannedBaseTicks());
                graphics.drawString(font, text("round_count", rounds), 8, 136, titleTextColor(), false);
                drawPreview(graphics, tile.plannedOutput(0), 126);
                drawPreview(graphics, tile.plannedOutput(1), 150);
            }
        }
        super.drawForegroundText(graphics, mouseX, mouseY);
    }

    private void drawPreview(GuiGraphics graphics, ItemStack stack, int x) {
        if (!stack.isEmpty()) {
            graphics.renderFakeItem(stack, x, 132);
            graphics.renderItemDecorations(font, stack, x, 132);
        }
    }
}
