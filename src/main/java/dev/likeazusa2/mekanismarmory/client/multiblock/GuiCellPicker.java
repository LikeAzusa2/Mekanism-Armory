package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.CellRecipes;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.CellRecipes.Plan;
import mekanism.api.chemical.ChemicalStack;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.CellMenu;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.CellSelection;
import java.util.List;
import java.util.Locale;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.scroll.GuiScrollBar;
import mekanism.client.gui.element.text.GuiTextField;
import mekanism.client.gui.element.window.GuiWindow;
import mekanism.common.inventory.container.SelectedWindowData.WindowType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import mekanism.client.render.MekanismRenderer;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.PacketDistributor;

import static dev.likeazusa2.mekanismarmory.client.multiblock.GuiCell.text;

final class GuiCellPicker extends GuiWindow {
    private static final int ROWS = 5;
    private final CellMenu menu;
    private final FluidStack feed;
    private final CellRecipes index;
    private final List<Plan> routes;
    private final MekanismButton[] rows = new MekanismButton[ROWS];
    private final Scroll scroll;
    private List<Plan> filtered;
    private int offset = -1;

    GuiCellPicker(GuiCell screen, CellMenu menu) {
        super(screen, (screen.getXSize() - 204) / 2, 22, 204, 168, WindowType.UNSPECIFIED);
        this.menu = menu;
        feed = menu.input();
        index = CellRecipes.get(Minecraft.getInstance().level.getRecipeManager());
        routes = filtered = index.from(feed);
        addChild(new GuiInnerScreen(screen, relativeX + 7, relativeY + 20, 42, 18, () -> List.of(text("search"))));
        var query = addChild(new GuiTextField(screen, this, relativeX + 51, relativeY + 20, 146, 18));
        query.setMaxLength(64);
        scroll = addChild(new Scroll(screen));
        for (int i = 0; i < ROWS; i++) {
            int row = i;
            rows[i] = addChild(new MekanismButton(screen, relativeX + 36, relativeY + 41 + i * 20, 144, 18,
                  Component.empty(), (el, x, y) -> {
                      int at = offset + row;
                      if (at >= 0 && at < filtered.size()) choose(filtered.get(at));
                      return true;
                  }, null));
        }
        addChild(new GuiInnerScreen(screen, relativeX + 7, relativeY + 143, 190, 18, this::summary));
        query.setResponder(value -> {
            String key = value.strip().toLowerCase(Locale.ROOT);
            filtered = key.isEmpty() ? routes : routes.stream().filter(r -> matches(r, key)).toList();
            scroll.reset();
            offset = -1;
            refreshRows();
        });
        query.setEnterHandler(() -> { if (filtered.size() == 1) choose(filtered.getFirst()); });
        refreshRows();
    }

    private static boolean matches(Plan p, String key) {
        return p.id().toString().contains(key) || matches(p.left(), key) || matches(p.right(), key);
    }

    private static boolean matches(ChemicalStack stack, String key) {
        return stack.getChemicalHolder().getRegisteredName().contains(key)
              || GuiCell.name(stack).getString().toLowerCase(Locale.ROOT).contains(key);
    }

    private boolean fits(Plan p) {
        for (int i = 0; i < 2; i++) if (menu.stored(i) > 0 && !ChemicalStack.isSameChemical(menu.product(i), p.output(i))) return false;
        return true;
    }

    private void choose(Plan p) {
        if (!fits(p) || index.obsolete() || feed != menu.input()) return;
        PacketDistributor.sendToServer(new CellSelection(menu.containerId, p.id()));
        close();
    }

    private List<Component> summary() {
        if (filtered.isEmpty()) return List.of(text("none"));
        for (int i = 0; i < ROWS && offset + i < filtered.size(); i++) {
            if (rows[i].isHovered()) {
                var route = filtered.get(offset + i);
                return List.of(fits(route) ? text("cost", route.input(), route.left().getAmount(), route.right().getAmount(), route.cost()) : text("status.5"));
            }
        }
        return List.of(text("count", filtered.size()));
    }

    @Override public void tick() {
        super.tick();
        if (index.obsolete() || menu.input() != feed || !menu.canChoose()) close();
        else {
            refreshRows();
            for (int i = 0; i < ROWS && offset + i < filtered.size(); i++) rows[i].active = fits(filtered.get(offset+i));
        }
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!isMouseOver(x, y)) return false;
        scroll.adjustScroll(vertical);
        refreshRows();
        return true;
    }

    private void refreshRows() {
        int next = scroll.getCurrentSelection();
        if (offset == next) return;
        offset = next;
        for (int i = 0; i < ROWS; i++) {
            var button = rows[i];
            button.visible = button.active = offset + i < filtered.size();
            if (!button.visible) continue;
            var route = filtered.get(offset + i);
            button.active = fits(route);
            boolean selected = menu.selectedIndex() >= 0 && menu.selectedIndex() < routes.size() && routes.get(menu.selectedIndex()) == route;
            button.setMessage(Component.literal(selected ? "✓ " : "").append(GuiCell.name(route.left())).append(" + ").append(GuiCell.name(route.right())));
        }
    }

    private void icon(GuiGraphics g, ChemicalStack stack, int x, int y) {
        var sprite = MekanismRenderer.getChemicalTexture(stack);
        if (sprite == null) return;
        MekanismRenderer.color(g, MekanismRenderer.getColorARGB(stack, 1));
        g.blit(x, y, 0, 12, 12, sprite);
        MekanismRenderer.resetColor(g);
    }

    @Override public void renderForeground(GuiGraphics g, int mx, int my) {
        refreshRows();
        super.renderForeground(g, mx, my);
        drawTitleText(g, text("recipes"), 6);
        for (int i = 0; i < ROWS && offset + i < filtered.size(); i++) {
            var plan = filtered.get(offset + i);
            icon(g, plan.left(), relativeX + 8, relativeY + 44 + i * 20);
            icon(g, plan.right(), relativeX + 21, relativeY + 44 + i * 20);
        }
    }

    private final class Scroll extends GuiScrollBar {
        Scroll(GuiCell screen) {
            super(screen, GuiCellPicker.this.relativeX + 183, GuiCellPicker.this.relativeY + 41,
                  98, () -> filtered.size(), () -> ROWS);
        }
        void reset() { scroll = 0; }
    }
}
