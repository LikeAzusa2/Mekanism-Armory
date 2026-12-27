package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMachine;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryMagazineOperations;
import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import java.util.ArrayList;
import java.util.List;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.window.GuiWindow;
import mekanism.client.gui.tooltip.TooltipUtils;
import mekanism.common.inventory.container.SelectedWindowData.WindowType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;

/** A movable Mekanism window. The machine and its inventory remain in the original menu. */
final class GuiIndustryPrograms extends GuiWindow {
    private static final int PAGE_SIZE = 15;
    private final GuiArmoryIndustry screen;
    private final List<RecipeHolder<ArmoryIndustryRecipe>> recipes;
    private final List<ProgramButton> buttons = new ArrayList<>(PAGE_SIZE);
    private final int pages;
    private int page;

    GuiIndustryPrograms(GuiArmoryIndustry screen) {
        super(screen, 6, 18, 164, screen.getTileEntity().machine() == ArmoryIndustryMachine.ASSEMBLER ? 138 : 117, WindowType.UNSPECIFIED);
        this.screen = screen;
        recipes = screen.getTileEntity().recipes();
        pages = Math.max(1, Math.ceilDiv(recipes.size(), PAGE_SIZE));
        for (int i = 0; i < recipes.size(); i++) {
            if (selected(recipes.get(i).id())) page = i / PAGE_SIZE;
        }
        addChild(new GuiInnerScreen(screen, relativeX + 7, relativeY + 19, 150, 17, () -> List.of(screen.programName(screen.getTileEntity().program())))
              .padding(4));
        for (int i = 0; i < Math.min(PAGE_SIZE, recipes.size()); i++) {
            int column = i % 5, row = i / 5;
            var button = new ProgramButton(screen, relativeX + 8 + column * 30, relativeY + 39 + row * 24, i);
            buttons.add(button);
            addChild(button);
        }
        if (screen.getTileEntity().machine() == ArmoryIndustryMachine.ASSEMBLER) {
            addMagazineButton(8, ArmoryMagazineOperations.FILL);
            addMagazineButton(83, ArmoryMagazineOperations.UNLOAD);
        }
        if (pages > 1) {
            updateButtons();
            addChild(new MekanismButton(screen, relativeX + 120, relativeY + 4, 16, 13, Component.literal("‹"), (e, x, y) -> turn(-1)));
            addChild(new MekanismButton(screen, relativeX + 140, relativeY + 4, 16, 13, Component.literal("›"), (e, x, y) -> turn(1)));
        }
    }

    private boolean turn(int direction) {
        page = Math.floorMod(page + direction, pages);
        updateButtons();
        return true;
    }

    private void updateButtons() {
        for (var button : buttons) button.visible = page * PAGE_SIZE + button.offset < recipes.size();
    }

    private void addMagazineButton(int x, ResourceLocation id) {
        Component label = GuiArmoryIndustry.text(id.equals(ArmoryMagazineOperations.FILL) ? "load_short" : "unload_short");
        addChild(new MekanismButton(screen, relativeX + x, relativeY + 112, 73, 18, label,
              (e, mx, my) -> choose(id), null) {
            @Override public void updateTooltip(int mouseX, int mouseY) {
                setTooltip(TooltipUtils.create(screen.programTooltip(id, true)));
            }

            @Override public void renderForeground(GuiGraphics graphics, int mouseX, int mouseY) {
                super.renderForeground(graphics, mouseX, mouseY);
                if (selected(id)) highlight(graphics, relativeX, relativeY, width, height);
            }
        });
    }

    private boolean selected(ResourceLocation id) {
        return screen.getTileEntity().program().equals(id);
    }

    private boolean choose(ResourceLocation id) {
        close();
        screen.select(id);
        return true;
    }

    private static void highlight(GuiGraphics graphics, int x, int y, int width, int height) {
        graphics.renderOutline(x, y, width, height, 0xFF0B523E);
        graphics.renderOutline(x + 1, y + 1, width - 2, height - 2, 0xFF60E0BA);
    }

    @Override protected int getTitlePadEnd() {
        return pages > 1 ? 42 : 0;
    }

    @Override public void renderForeground(GuiGraphics graphics, int mouseX, int mouseY) {
        super.renderForeground(graphics, mouseX, mouseY);
        Component title = pages > 1 ? GuiArmoryIndustry.text("page", page + 1, pages) : GuiArmoryIndustry.text("programs");
        drawTitleText(graphics, title, 6);
    }

    private final class ProgramButton extends MekanismButton {
        private final int offset;

        private ProgramButton(GuiArmoryIndustry gui, int x, int y, int offset) {
            super(gui, x, y, 28, 22, Component.empty(), (e, mx, my) -> {
                int i = page * PAGE_SIZE + offset;
                return i < recipes.size() && choose(recipes.get(i).id());
            }, null);
            this.offset = offset;
        }

        @Override public void updateTooltip(int mouseX, int mouseY) {
            int i = page * PAGE_SIZE + offset;
            if (i >= recipes.size()) clearTooltip();
            else setTooltip(TooltipUtils.create(screen.programTooltip(recipes.get(i).id(), true)));
        }

        @Override public void renderForeground(GuiGraphics graphics, int mouseX, int mouseY) {
            int i = page * PAGE_SIZE + offset;
            if (i >= recipes.size()) return;
            var entry = recipes.get(i);
            if (selected(entry.id())) highlight(graphics, relativeX, relativeY, width, height);
            gui().renderItemWithOverlay(graphics, entry.value().result(), relativeX + 6, relativeY + 3, 1, null);
        }
    }
}
