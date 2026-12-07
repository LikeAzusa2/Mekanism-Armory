package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.*;
import java.util.ArrayList;
import java.util.List;
import mekanism.client.gui.GuiMekanismTile;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.bar.GuiDynamicHorizontalRateBar;
import mekanism.client.gui.element.bar.GuiBar.IBarInfoHandler;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.gauge.GaugeType;
import mekanism.client.gui.element.gauge.GuiChemicalGauge;
import mekanism.client.gui.element.tab.GuiEnergyTab;
import mekanism.common.lib.Color;
import mekanism.common.lib.Color.ColorFunction;
import mekanism.common.util.text.EnergyDisplay;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class GuiArmoryMultiblock extends GuiMekanismTile<ArmoryMultiblockTile, ArmoryMultiblockMenu> {
    public GuiArmoryMultiblock(ArmoryMultiblockMenu menu, Inventory inv, Component title) {
        super(menu, inv, title); dynamicSlots = true; imageHeight += 54; inventoryLabelY = imageHeight - 92;
    }
    @Override protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new GuiChemicalGauge(() -> tile.getMultiblock().inputTank, () -> tile.getMultiblock().getChemicalTanks(null), GaugeType.STANDARD, this, 7, 20));
        addRenderableWidget(new GuiChemicalGauge(() -> tile.getMultiblock().outputTank, () -> tile.getMultiblock().getChemicalTanks(null), GaugeType.STANDARD, this, 145, 20));
        if (tile.kind() != MegastructureKind.SYNTHESIS) {
            addRenderableWidget(new GuiChemicalGauge(() -> tile.getMultiblock().secondaryTank, () -> tile.getMultiblock().getChemicalTanks(null), GaugeType.STANDARD, this, 27, 20));
        }
        int x = tile.kind() != MegastructureKind.SYNTHESIS ? 48 : 28;
        addRenderableWidget(new GuiInnerScreen(this, x, 20, 143 - x, 61, this::statusLines).padding(3).spacing(1).textScale(0.68F));
        addRenderableWidget(new GuiInnerScreen(this, 7, 85, 156, 24, () -> List.of(
              Component.translatable("multiblock.mekanismarmory.recipe." + tile.kind().id),
              Component.translatable("multiblock.mekanismarmory.rate." + tile.kind().id))).padding(3).spacing(1).textScale(0.62F));
        addRenderableWidget(new GuiVerticalPowerBar(this, tile.getMultiblock().energy, 165, 20, 61));
        addRenderableWidget(new GuiEnergyTab(this, () -> List.of(
              Component.translatable("multiblock.mekanismarmory.power", EnergyDisplay.of(Math.abs(tile.getMultiblock().lastEnergy)).getTextComponent()),
              EnergyDisplay.of(tile.getMultiblock().energy).getTextComponent())));
        addRenderableWidget(new GuiDynamicHorizontalRateBar(this, new IBarInfoHandler() {
            @Override public Component getTooltip() { return Component.translatable("multiblock.mekanismarmory.progress",
                  tile.kind() == MegastructureKind.FUSION ? tile.getMultiblock().ignitionTicks : tile.getMultiblock().progress % 200); }
            @Override public double getLevel() { return tile.getMultiblock().scaledProgress(); }
        }, 7, 112, 156, ColorFunction.scale(Color.rgbi(45, 45, 50), Color.rgbi(
              tile.kind().color >> 16 & 255, tile.kind().color >> 8 & 255, tile.kind().color & 255))));
        addRenderableWidget(new MekanismButton(this, 7, 124, 54, 16, Component.translatable("multiblock.mekanismarmory.toggle"), (element, mx, my) -> choose(0)));
    }
    private List<Component> statusLines() {
        var data = tile.getMultiblock(); List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable("multiblock.mekanismarmory.status." + ArmoryMultiblockData.Status.values()[data.status].name().toLowerCase(java.util.Locale.ROOT)));
        lines.add(Component.translatable("multiblock.mekanismarmory.power", EnergyDisplay.of(Math.abs(data.lastEnergy)).getTextComponent()));
        if (tile.kind() == MegastructureKind.FUSION) lines.add(Component.translatable("multiblock.mekanismarmory.catalyst", data.catalystTicks));
        else lines.add(Component.translatable("multiblock.mekanismarmory.production", data.lastProduced));
        if (tile.isPort()) lines.add(Component.translatable(tile.mode().translationKey(tile.kind())));
        return lines;
    }
    private boolean choose(int button) {
        if (minecraft == null || minecraft.gameMode == null) return false;
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button); return true;
    }
    @Override protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        renderTitleText(graphics); renderInventoryText(graphics); super.drawForegroundText(graphics, mouseX, mouseY);
    }
}
