package dev.likeazusa2.mekanismarmory.client.weapon;

import dev.likeazusa2.mekanismarmory.common.weapon.FieldSupplies.Row;
import dev.likeazusa2.mekanismarmory.common.weapon.FieldSupplyMenu;
import java.util.List;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.element.GuiElement;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.tooltip.TooltipUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Inventory;

public final class GuiFieldSupply extends GuiMekanism<FieldSupplyMenu> {
    private static final int FIRST = 52;
    private static final int STEP = 21;
    private final int visibleRows;
    private final MekanismButton[] take;
    private final MekanismButton[] store;
    private int page;

    public GuiFieldSupply(FieldSupplyMenu menu, Inventory bag, Component title) {
        super(menu, bag, title);
        visibleRows = menu.pages().getFirst().rows().size();
        take = new MekanismButton[visibleRows];
        store = new MekanismButton[visibleRows];
        dynamicSlots = false;
        imageWidth = 254;
        imageHeight = FIRST + visibleRows * STEP + 27;
    }

    private static MutableComponent text(String key, Object... args) {
        return Component.translatable(FieldSupplyMenu.LANG + key, args);
    }

    private int index(int line) {
        return page * visibleRows + line;
    }

    private Component specification() {
        return text("capacity", menu.kind().code, menu.pages().get(page).capacity());
    }

    @Override
    protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new GuiInnerScreen(this, 7, 18, 145, 18, () -> List.of(text("frequency", menu.frequencyName()))));
        if (menu.pages().size() > 1) {
            addRenderableWidget(new MekanismButton(this, 155, 18, 92, 18, specification(), (button, x, y) -> {
                page = (page + 1) % menu.pages().size();
                button.setMessage(specification());
                updateButtons();
                return true;
            })).setTooltip(Tooltip.create(text("cycle")));
        } else {
            addRenderableWidget(new GuiInnerScreen(this, 155, 18, 92, 18, () -> List.of(specification())));
        }
        for (int i = 0; i < visibleRows; i++) {
            int line = i;
            int y = FIRST + i * STEP;
            addRenderableWidget(new GuiElement(this, 7, y, 160, 19) {
                @Override
                public void updateTooltip(int mouseX, int mouseY) {
                    int id = index(line);
                    Row row = menu.row(id);
                    setTooltip(TooltipUtils.create(List.of(row.icon().getHoverName(),
                          text(row.label()).withStyle(ChatFormatting.AQUA),
                          text("counts", menu.stock(id), menu.carried(id)).withStyle(ChatFormatting.GRAY),
                          text("batch", row.batch()).withStyle(ChatFormatting.GRAY))));
                }
            });
            take[i] = addRenderableWidget(new MekanismButton(this, 169, y, 38, 19, text("take"),
                  (button, mx, my) -> transfer(line, false)));
            store[i] = addRenderableWidget(new MekanismButton(this, 209, y, 38, 19, text("store"),
                  (button, mx, my) -> transfer(line, true)));
        }
        addRenderableWidget(new GuiInnerScreen(this, 7, imageHeight - 25, 240, 18, () -> List.of(status())));
        updateButtons();
    }

    private boolean transfer(int line, boolean deposit) {
        if (minecraft.gameMode == null || minecraft.player == null || minecraft.player.containerMenu != menu) return false;
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, index(line) * 2 + (deposit ? 1 : 0));
        return true;
    }

    private Component status() {
        int button = menu.lastButton();
        if (button < 0) return text("hint");
        boolean deposit = (button & 1) == 1;
        if (menu.transferred() == 0) return text(deposit ? "store_failed" : "take_failed").withStyle(ChatFormatting.RED);
        return text(deposit ? "stored" : "taken", menu.transferred(), text(menu.row(button / 2).label()))
              .withStyle(ChatFormatting.GREEN);
    }

    private void updateButtons() {
        for (int i = 0; i < visibleRows; i++) {
            take[i].active = menu.stock(index(i)) > 0;
            store[i].active = menu.carried(index(i)) > 0;
        }
    }

    @Override
    public void containerTick() {
        super.containerTick();
        updateButtons();
    }

    @Override
    protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        renderTitleText(graphics);
        graphics.drawString(font, text("item"), 10, 40, titleTextColor(), false);
        right(graphics, "QIO", 130, 40, titleTextColor());
        right(graphics, text("pack").getString(), 164, 40, titleTextColor());
        for (int i = 0; i < visibleRows; i++) {
            int id = index(i);
            Row row = menu.row(id);
            int y = FIRST + i * STEP;
            graphics.fill(7, y, 167, y + 19, (i & 1) == 0 ? 0x18000000 : 0x10000000);
            graphics.renderItem(row.icon(), 9, y + 1);
            graphics.drawString(font, text(row.label()), 28, y + 5, titleTextColor(), false);
            long count = menu.stock(id);
            right(graphics, compact(count), 130, y + 5, count == 0 ? 0x787878 : 0x10536B);
            int pack = menu.carried(id);
            right(graphics, Integer.toString(pack), 164, y + 5, pack == 0 ? 0x787878 : titleTextColor());
        }
        super.drawForegroundText(graphics, mouseX, mouseY);
    }

    private void right(GuiGraphics graphics, String text, int end, int y, int color) {
        graphics.drawString(font, text, end - font.width(text), y, color, false);
    }

    private static String compact(long count) {
        if (count < 100_000) return Long.toString(count);
        int unit = 0;
        while (count >= 1_000) {
            count /= 1_000;
            unit++;
        }
        return Long.toString(count) + " kMGTPE".charAt(unit);
    }
}
