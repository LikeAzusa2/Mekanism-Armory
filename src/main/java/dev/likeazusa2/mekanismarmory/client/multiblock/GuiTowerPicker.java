package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Route;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Tower;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.TowerMenu;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.TowerSelection;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.PacketDistributor;

import static dev.likeazusa2.mekanismarmory.client.multiblock.GuiTower.text;

final class GuiTowerPicker extends GuiWindow {
    private static final int ROWS = 5;
    private final int slot;
    private final TowerMenu menu;
    private final FluidStack feed;
    private final DistillationRoutes index;
    private final List<Route> routes;
    private final MekanismButton[] rows = new MekanismButton[ROWS];
    private final Scroll scroll;
    private List<Route> filtered;
    private int offset = -1;

    GuiTowerPicker(GuiTower screen, TowerMenu menu, int slot) {
        super(screen, (screen.getXSize() - 204) / 2, 22, 204, 168, WindowType.UNSPECIFIED);
        this.slot = slot;
        this.menu = menu;
        feed = menu.input();
        index = DistillationRoutes.get(Minecraft.getInstance().level.getRecipeManager());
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
                      if (at >= 0 && at < filtered.size()) choose(filtered.get(at).product());
                      return true;
                  }, null));
        }
        addChild(new GuiInnerScreen(screen, relativeX + 7, relativeY + 143, 120, 18, this::summary));
        var clear = addChild(new MekanismButton(screen, relativeX + 130, relativeY + 143, 67, 18,
              text("clear"), (el, x, y) -> { choose(Product.EMPTY); return true; }, null));
        clear.active = !menu.product(slot).empty();
        query.setResponder(value -> {
            String key = value.strip().toLowerCase(Locale.ROOT);
            filtered = key.isEmpty() ? routes : routes.stream().filter(r -> matches(r.product(), key)).toList();
            scroll.reset();
            offset = -1;
            refreshRows();
        });
        query.setEnterHandler(() -> { if (filtered.size() == 1) choose(filtered.getFirst().product()); });
        refreshRows();
    }

    private static boolean matches(Product product, String key) {
        var id = product.gas() ? product.chemical().getChemicalHolder().getRegisteredName()
              : BuiltInRegistries.FLUID.getKey(product.fluid().getFluid()).toString();
        return id.contains(key) || GuiTower.name(product).getString().toLowerCase(Locale.ROOT).contains(key)
              || product.name().getString().toLowerCase(Locale.ROOT).contains(key);
    }

    private void choose(Product target) {
        if (menu.value(6 + slot) == 0 && !index.obsolete() && feed == menu.input()) {
            PacketDistributor.sendToServer(new TowerSelection(menu.containerId, slot, target));
        }
        close();
    }

    private List<Component> summary() {
        if (filtered.isEmpty()) return List.of(text("none"));
        for (int i = 0; i < ROWS && offset + i < filtered.size(); i++) {
            if (rows[i].isHovered()) {
                var route = filtered.get(offset + i);
                return List.of(text("cost", route.steps(), route.input(), route.output(), route.work() * Tower.JOULES));
            }
        }
        return List.of(text("count", filtered.size()));
    }

    @Override public void tick() {
        super.tick();
        if (index.obsolete() || menu.input() != feed || menu.value(6 + slot) != 0) close();
        else refreshRows();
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
            var product = route.product();
            var name = GuiTower.name(product);
            button.setMessage(text(product.gas() ? "gas" : "liquid", name));
        }
    }

    @Override public void renderForeground(GuiGraphics g, int mx, int my) {
        refreshRows();
        super.renderForeground(g, mx, my);
        drawTitleText(g, text("select", slot + 1), 6);
        for (int i = 0; i < ROWS && offset + i < filtered.size(); i++) {
            GuiTower.icon(g, filtered.get(offset + i).product(), relativeX + 8, relativeY + 44 + i * 20);
        }
    }

    private final class Scroll extends GuiScrollBar {
        Scroll(GuiTower screen) {
            super(screen, GuiTowerPicker.this.relativeX + 183, GuiTowerPicker.this.relativeY + 41,
                  98, () -> filtered.size(), () -> ROWS);
        }
        void reset() { scroll = 0; }
    }
}
