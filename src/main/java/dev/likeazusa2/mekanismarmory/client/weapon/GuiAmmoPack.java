package dev.likeazusa2.mekanismarmory.client.weapon;

import dev.likeazusa2.mekanismarmory.common.pack.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.element.GuiInsetElement;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.tab.GuiEnergyTab;
import mekanism.client.gui.element.tab.GuiQIOFrequencyTab;
import mekanism.client.gui.element.tab.GuiSecurityTab;
import mekanism.client.gui.element.window.GuiWindow;
import mekanism.common.inventory.container.SelectedWindowData.WindowType;
import mekanism.common.util.MekanismUtils;
import mekanism.common.util.StorageUtils;
import mekanism.common.util.text.EnergyDisplay;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class GuiAmmoPack extends GuiMekanism<PackMenu> {
    public GuiAmmoPack(PackMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageHeight = menu.getInventoryYOffset() + 82;
        inventoryLabelY = imageHeight - 94;
        dynamicSlots = true;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable(AmmoPack.LANG + key, args);
    }

    @Override protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new GuiSecurityTab(this, menu.hand()));
        if (menu.tier() == 5) addRenderableWidget(new GuiQIOFrequencyTab(this, menu.hand()) {
            @Override public void onClick(double x, double y, int button) { send(10); }
        }).setTooltip(Tooltip.create(text("frequency")));
        if (menu.tier() > 1) addRenderableWidget(new GuiEnergyTab(this, () -> {
            var lines = new ArrayList<Component>();
            StorageUtils.addStoredEnergy(menu.pack(), lines, true);
            if (menu.pack().getItem() instanceof AmmoPack p) {
                lines.add(text("cost", EnergyDisplay.of(p.cost)));
                if (p.tier >= 4) lines.add(text("phase_cost", EnergyDisplay.of(p.tier == 4 ? 2000 : 1000)));
                if (p.tier == 5) lines.add(text("qio_cost", EnergyDisplay.of(500)));
            }
            return lines;
        })).move(0, imageHeight - 169);
        addRenderableWidget(new GuiInsetElement<Object>(MekanismUtils.getResource(MekanismUtils.ResourceType.GUI, "configuration.png"),
              this, null, -26, menu.tier() == 5 ? 34 : 6, 26, 18, true) {
            @Override protected void colorTab(GuiGraphics g) { }
            @Override public void onClick(double x, double y, int button) { addWindow(new Settings()); }
        }).setTooltip(Tooltip.create(text("settings")));
    }

    @Override protected void drawForegroundText(GuiGraphics g, int x, int y) {
        renderTitleText(g);
        renderInventoryText(g);
        super.drawForegroundText(g, x, y);
    }

    private void send(int id) {
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }

    private final class Settings extends GuiWindow {
        private final List<PackOption> flags = new ArrayList<>();
        private final List<MekanismButton> buttons = new ArrayList<>();
        private final int first;
        private int previous = -1;
        private final ItemStack[] icons = java.util.Arrays.stream(Ammo.values()).map(Ammo::round).toArray(ItemStack[]::new);

        Settings() {
            super(GuiAmmoPack.this, -26, 0, 228, switch (menu.tier()) {
                case 1 -> 46;
                case 2 -> 193;
                case 5 -> 103;
                default -> 212;
            }, WindowType.UNSPECIFIED);
            for (PackOption option : PackOption.values()) {
                if (option.tier > menu.tier() || option.tier == 5) continue;
                int i = flags.size();
                flags.add(option);
                var button = addChild(new MekanismButton(GuiAmmoPack.this, relativeX + 7 + i % 2 * 108, relativeY + 20 + i / 2 * 18,
                      106, 17, Component.empty(), (btn, x, y) -> { send(option.ordinal()); return true; }));
                button.setTooltip(Tooltip.create(text(option.name().toLowerCase(Locale.ROOT) + "_help")));
                buttons.add(button);
            }
            first = 36 + (flags.size() + 1) / 2 * 18;
            if (menu.tier() == 5) {
                addChild(new MekanismButton(GuiAmmoPack.this, relativeX+7, relativeY+77, 214, 18,
                      text("wireless"), (btn,x,y)->{send(10);return true;}));
                return;
            }
            if (menu.tier() >= 2) for (int i = 0; i < icons.length; i++) {
                for (int sign=0;sign<2;sign++) {
                    int id=20+4*i+sign;
                    addChild(new MekanismButton(GuiAmmoPack.this,relativeX+(sign==0?119:173), relativeY+first+i*17,
                          16,16,Component.literal(sign==0?"-":"+"),(btn,x,y)->{send(id);return true;}))
                          .setTooltip(Tooltip.create(icons[i].getHoverName()));
                }
            }
        }

        @Override public void renderForeground(GuiGraphics g, int mx, int my) {
            ItemStack pack = menu.pack();
            int disabled = pack.getOrDefault(dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData.PACK_DISABLED, 0);
            if (previous != disabled) {
                previous = disabled;
                updateButtons(pack);
            }
            super.renderForeground(g, mx, my);
            drawTitleText(g, text("settings"), 6);
            if (menu.tier() < 2 || menu.tier() == 5) return;
            drawTargets(g, pack);
        }

        private void updateButtons(ItemStack pack) {
            for (int i = 0; i < flags.size(); i++) {
                var flag = flags.get(i);
                boolean on = flag.on(pack);
                var msg = Component.literal(on ? "✓ " : "× ").append(text(flag.name().toLowerCase(Locale.ROOT)))
                      .withColor(on ? 0x81FFB0 : 0xFFC1B2);
                if (!msg.equals(buttons.get(i).getMessage())) buttons.get(i).setMessage(msg);
            }
        }

        private void drawTargets(GuiGraphics g, ItemStack pack) {
            label(g,text("magazines"),relativeX+154,relativeY+first-12);
            for (Ammo ammo:Ammo.values()) {
                int y=relativeY+first+17*ammo.ordinal();
                var icon=icons[ammo.ordinal()];
                g.renderItem(icon,relativeX+8,y);
                g.drawString(font,font.plainSubstrByWidth(icon.getHoverName().getString(),88),relativeX+28,y+4,0x404040,false);
                label(g,Component.literal(Integer.toString(ammo.target(pack,false))),relativeX+154,y+4);
            }
        }

        private void label(GuiGraphics g, Component message, int x, int y) {
            g.drawString(font, message, x - font.width(message) / 2, y, 0x404040, false);
        }
    }
}
