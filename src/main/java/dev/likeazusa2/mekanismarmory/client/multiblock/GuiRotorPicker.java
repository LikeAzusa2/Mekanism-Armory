package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.RotorRecipes;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.RotorRecipes.Plan;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.RotorMenu;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.RotorSelection;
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
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import static dev.likeazusa2.mekanismarmory.client.multiblock.GuiRotor.text;

final class GuiRotorPicker extends GuiWindow {
    private static final int ROWS = 5;
    private final RotorMenu menu;
    private final Product feed;
    private final RotorRecipes index;
    private final List<Plan> routes;
    private final MekanismButton[] rows = new MekanismButton[ROWS];
    private final Scroll scroll;
    private List<Plan> filtered;
    private int offset = -1;

    GuiRotorPicker(GuiRotor screen, RotorMenu menu) {
        super(screen, (screen.getXSize() - 204) / 2, 22, 204, 168, WindowType.UNSPECIFIED);
        this.menu = menu;
        feed = menu.input();
        index = RotorRecipes.get(Minecraft.getInstance().level.getRecipeManager());
        routes = filtered = index.from(feed);
        addChild(new GuiInnerScreen(screen, relativeX + 7, relativeY + 20, 42, 18, () -> List.of(text("search"))));
        var query = addChild(new GuiTextField(screen, this, relativeX + 51, relativeY + 20, 146, 18));
        query.setMaxLength(64);
        scroll = addChild(new Scroll(screen));
        for (int i = 0; i < ROWS; i++) {
            int row = i;
            rows[i] = addChild(new MekanismButton(screen, relativeX + 23, relativeY + 41 + i * 20, 157, 18,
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

    private static Component name(Product result) {
        var label = GuiTower.name(result);
        if (label.getContents() instanceof TranslatableContents key && !I18n.exists(key.getKey())) {
            if (result.gas()) return GuiCell.name(result.chemical());
            return Component.literal(BuiltInRegistries.FLUID.getKey(result.fluid().getFluid()).getPath().replace('_', ' '));
        }
        return label;
    }

    private static boolean matches(Plan p, String key) {
        var result = p.result();
        String id = result.gas() ? result.chemical().getChemicalHolder().getRegisteredName()
              : BuiltInRegistries.FLUID.getKey(result.fluid().getFluid()).toString();
        return p.id().toString().contains(key) || id.contains(key) || name(result).getString().toLowerCase(Locale.ROOT).contains(key);
    }

    private boolean fits(Plan p) { return menu.outputAmount() == 0 || menu.output().equals(p.result()); }

    private void choose(Plan p) {
        if (!fits(p) || index.obsolete() || feed != menu.input()) return;
        PacketDistributor.sendToServer(new RotorSelection(menu.containerId, p.id()));
        close();
    }

    private List<Component> summary() {
        if (filtered.isEmpty()) return List.of(text("none"));
        for (int i = 0; i < ROWS && offset + i < filtered.size(); i++) {
            if (rows[i].isHovered()) {
                var route = filtered.get(offset + i);
                return List.of(fits(route) ? text("cost", route.input(), route.output(), RotorRecipes.cost()) : text("status.5"));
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
            button.setMessage(Component.literal(selected ? "✓ " : "").append(name(route.result())));
        }
    }

    @Override public void renderForeground(GuiGraphics g, int mx, int my) {
        refreshRows();
        super.renderForeground(g, mx, my);
        drawTitleText(g, text("recipes"), 6);
        for (int i = 0; i < ROWS && offset + i < filtered.size(); i++) {
            var plan = filtered.get(offset + i);
            GuiTower.icon(g, plan.result(), relativeX + 8, relativeY + 44 + i * 20);
        }
    }

    private final class Scroll extends GuiScrollBar {
        Scroll(GuiRotor screen) {
            super(screen, GuiRotorPicker.this.relativeX + 183, GuiRotorPicker.this.relativeY + 41,
                  98, () -> filtered.size(), () -> ROWS);
        }
        void reset() { scroll = 0; }
    }
}
