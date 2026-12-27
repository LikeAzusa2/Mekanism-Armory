package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.common.pump.IndustrialPump;
import java.util.List;
import mekanism.client.gui.GuiMekanismTile;
import mekanism.client.gui.element.GuiDownArrow;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.gauge.GaugeType;
import mekanism.client.gui.element.gauge.GuiFluidGauge;
import mekanism.client.gui.element.tab.GuiEnergyTab;
import mekanism.common.MekanismLang;
import mekanism.common.inventory.container.tile.MekanismTileContainer;
import mekanism.common.inventory.warning.WarningTracker.WarningType;
import mekanism.common.util.text.EnergyDisplay;
import mekanism.common.util.text.TextUtils;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class GuiIndustrialPump extends GuiMekanismTile<IndustrialPump, MekanismTileContainer<IndustrialPump>> {
    public GuiIndustrialPump(MekanismTileContainer<IndustrialPump> menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        dynamicSlots = true;
        titleLabelY = 5;
        inventoryLabelY += 2;
    }

    @Override
    protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new GuiInnerScreen(this, 54, 23, 80, 42, this::readout).textScale(.9F).centerY());
        addRenderableWidget(new GuiDownArrow(this, 32, 39));
        addRenderableWidget(new GuiFluidGauge(tile::tank, () -> tile.getFluidTanks(null), GaugeType.STANDARD, this, 6, 13))
              .warning(WarningType.NO_SPACE_IN_OUTPUT, () -> tile.tank().getNeeded() == 0);
        addRenderableWidget(new GuiVerticalPowerBar(this, tile.energy(), 164, 15))
              .warning(WarningType.NOT_ENOUGH_ENERGY, () -> tile.energy().isEmpty() && tile.energy().getEnergyPerTick() > 0);
        addRenderableWidget(new GuiEnergyTab(this, tile.energy(), tile::usage));
    }

    private List<Component> readout() {
        var stored = tile.tank().getFluid();
        var energy = EnergyDisplay.of(tile.energy().getEnergy()).getTextComponent();
        boolean flowing = stored.isEmpty();
        if (flowing) stored = tile.throughput();
        if (stored.isEmpty()) return List.of(energy, MekanismLang.NO_FLUID.translate());
        return List.of(energy, stored.getHoverName(), Component.literal(TextUtils.format(stored.getAmount()) + (flowing ? " mB/t" : " mB")));
    }

    @Override
    protected void drawForegroundText(GuiGraphics graphics, int x, int y) {
        renderTitleText(graphics);
        renderInventoryText(graphics);
        super.drawForegroundText(graphics, x, y);
    }
}
