package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.*;
import dev.likeazusa2.mekanismarmory.common.recipe.PlantRecipe;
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
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.Nullable;

public final class GuiArmoryMultiblock extends GuiMekanismTile<ArmoryMultiblockTile, ArmoryMultiblockMenu> {
    private @Nullable GuiInnerScreen recipePanel;

    public @Nullable GuiInnerScreen recipePanel() {
        return recipePanel;
    }

    public GuiArmoryMultiblock(ArmoryMultiblockMenu menu, Inventory inv, Component title) {
        super(menu, inv, title); dynamicSlots = true; imageHeight += ArmoryMultiblockMenu.EXTRA_HEIGHT; inventoryLabelY = imageHeight - 92;
    }
    @Override protected void addGuiElements() {
        super.addGuiElements();
        boolean corona = tile.kind() == MegastructureKind.CORONA;
        boolean secondary = !corona && tile.kind() != MegastructureKind.SYNTHESIS;
        addRenderableWidget(new GuiChemicalGauge(() -> tile.getMultiblock().inputTank, () -> tile.getMultiblock().getChemicalTanks(null), GaugeType.STANDARD, this, 7, 20));
        if (!corona) {
            addRenderableWidget(new GuiChemicalGauge(() -> tile.getMultiblock().outputTank, () -> tile.getMultiblock().getChemicalTanks(null), GaugeType.STANDARD, this, 145, 20));
        }
        if (secondary) {
            addRenderableWidget(new GuiChemicalGauge(() -> tile.getMultiblock().secondaryTank, () -> tile.getMultiblock().getChemicalTanks(null), GaugeType.STANDARD, this, 27, 20));
        }
        if (corona) {
            // Charging and generated energy never share a tank. Show charging by the fuel gauge.
            addRenderableWidget(new GuiVerticalPowerBar(this, new IBarInfoHandler() {
                @Override public Component getTooltip() {
                    return Component.translatable("multiblock.mekanismarmory.corona.ignition",
                          EnergyDisplay.of(tile.getMultiblock().ignitionEnergy).getTextComponent());
                }
                @Override public double getLevel() {
                    var charge = tile.getMultiblock().ignitionEnergy;
                    return (double) charge.getEnergy() / charge.getMaxEnergy();
                }
            }, 28, 20, 61));
        }
        int x = secondary ? 48 : corona ? 37 : 28;
        addRenderableWidget(new GuiInnerScreen(this, x, 20, (corona ? 163 : 143) - x, 61, this::statusLines).padding(3).spacing(1).textScale(0.68F));
        recipePanel = addRenderableWidget(new GuiInnerScreen(this, 7, 85, corona ? 106 : 162, 24, this::recipeLines).padding(3).spacing(1).textScale(0.62F));
        if (corona) {
            var cool = new MekanismButton(this, 116, 85, 53, 24, Component.translatable("multiblock.mekanismarmory.corona.cool"),
                  (element, mx, my) -> choose(ArmoryMultiblockMenu.COOL_DOWN)) {
                @Override public void tick() {
                    super.tick();
                    var data = tile.getMultiblock();
                    active = !data.enabled && data.ignitionTicks > 0;
                }
            };
            cool.active = false;
            cool.setTooltip(Tooltip.create(Component.translatable("multiblock.mekanismarmory.corona.cool_hint")));
            addRenderableWidget(cool);
        }
        addRenderableWidget(new GuiVerticalPowerBar(this, tile.getMultiblock().energy, 165, 20, 61));
        addRenderableWidget(new GuiEnergyTab(this, () -> List.of(
              Component.translatable("multiblock.mekanismarmory.power", EnergyDisplay.of(Math.abs(tile.getMultiblock().lastEnergy)).getTextComponent()),
              EnergyDisplay.of(tile.getMultiblock().energy).getTextComponent())));
        addRenderableWidget(new GuiDynamicHorizontalRateBar(this, new IBarInfoHandler() {
            @Override public Component getTooltip() {
                var data = tile.getMultiblock();
                if (corona) return charging(data);
                if (data.kind == MegastructureKind.SYNTHESIS) return productionRate(data);
                return data.lunar ? Component.translatable("multiblock.mekanismarmory.progress.lunar",
                      data.processTicks(), data.lunarTicks())
                      : Component.translatable("multiblock.mekanismarmory.progress", data.processTicks(), data.kind == MegastructureKind.FUSION ? 200 : data.recipe() == null ? 0 : data.recipe().ticks());
            }
            @Override public double getLevel() { return tile.getMultiblock().scaledProgress(); }
        }, 7, 130, 160, ColorFunction.scale(Color.rgbi(45, 45, 50), Color.rgbi(
              tile.kind().color >> 16 & 255, tile.kind().color >> 8 & 255, tile.kind().color & 255))));
        addRenderableWidget(new MekanismButton(this, 7, 112, 79, 16, Component.translatable("multiblock.mekanismarmory.toggle"),
              (element, mx, my) -> choose(ArmoryMultiblockMenu.TOGGLE_POWER)));
        addRenderableWidget(new MultiblockMuteButton(this, 112, () -> tile.getMultiblock().muted,
              menu.containerId, ArmoryMultiblockMenu.TOGGLE_MUTE));
    }
    private PlantRecipe displayed;
    private int displayedRate;
    private boolean displayedLunar;
    private List<Component> lines = List.of();

    private static Component chemical(PlantRecipe.Port port) {
        return Component.literal(port.amount() + " mB ").append(port.chemical().getTextComponent());
    }

    private List<Component> recipeLines() {
        var data = tile.getMultiblock();
        var r = data.recipe();
        int rate = data.synthesisRate();
        if (displayed == r && displayedRate == rate && displayedLunar == data.lunar) return lines;
        displayed = r;
        displayedRate = rate;
        displayedLunar = data.lunar;
        if (r == null) return lines = List.of();
        String key = "multiblock.mekanismarmory.recipe." + data.kind.id;
        String power = "multiblock.mekanismarmory.rate." + data.kind.id;
        Component energy = EnergyDisplay.of(r.energy()).getTextComponent();
        lines = switch (data.kind) {
            case CORONA -> List.of(Component.translatable(key, chemical(r.primary()), energy),
                  Component.translatable(power, EnergyDisplay.of(ArmoryMultiblockData.CORONA_IGNITION_ENERGY
                        * ArmoryMultiblockData.CORONA_IGNITION_TICKS).getTextComponent(), EnergyDisplay.of(r.energyPerTick()).getTextComponent()));
            case FUSION -> List.of(Component.translatable(key, chemical(r.primary()), chemical(r.secondary()), energy),
                  r.catalyst().<Component>map(c -> Component.translatable(power, chemical(c.input()), c.ticks(),
                        EnergyDisplay.of(c.energyPerTick()).getTextComponent())).orElse(Component.empty()));
            case SYNTHESIS -> List.of(Component.translatable(key, chemical(r.primary()), energy, chemical(r.product())),
                  Component.translatable(power, rate * r.product().amount(), EnergyDisplay.of(rate * r.energyPerTick()).getTextComponent()));
            case CONDENSER -> List.of(Component.translatable(key, chemical(r.primary()), chemical(r.secondary())),
                  Component.translatable(data.lunar ? "multiblock.mekanismarmory.rate.lunar" : power, chemical(r.product()),
                        energy, data.lunar ? r.lunarTicks() : r.ticks()));
        };
        return lines;
    }

    private static Component productionRate(ArmoryMultiblockData data) {
        var recipe = data.recipe();
        return Component.translatable("multiblock.mekanismarmory.synthesis.throughput", data.lastProduced,
              recipe == null ? 0 : data.synthesisRate() * recipe.product().amount());
    }
    private static Component charging(ArmoryMultiblockData data) {
        return Component.translatable("multiblock.mekanismarmory.corona.charging",
              data.ignitionTicks, ArmoryMultiblockData.CORONA_IGNITION_TICKS);
    }
    private List<Component> statusLines() {
        var data = tile.getMultiblock(); List<Component> lines = new ArrayList<>();
        var status = Component.translatable("multiblock.mekanismarmory.status." + ArmoryMultiblockData.Status.values()[data.status].name().toLowerCase(java.util.Locale.ROOT));
        lines.add(status);
        if (data.kind == MegastructureKind.CORONA) {
            // GuiInnerScreen scales glyphs but reserves ten pixels per row even at a reduced text scale.
            if (tile.isPort()) status.append(" · ").append(Component.translatable(tile.mode().translationKey(tile.kind())));
            lines.add(data.ignitionTicks < ArmoryMultiblockData.CORONA_IGNITION_TICKS ? charging(data)
                  : Component.translatable("multiblock.mekanismarmory.corona.generated", EnergyDisplay.of(Math.max(0, data.lastEnergy)).getTextComponent()));
            lines.add(Component.translatable("multiblock.mekanismarmory.corona.exported", EnergyDisplay.of(data.lastExported).getTextComponent()));
            lines.add(Component.translatable("multiblock.mekanismarmory.corona.fuel", data.inputTank.getStored()));
            lines.add(Component.translatable("multiblock.mekanismarmory.corona.remaining", EnergyDisplay.of(data.generationRemaining).getTextComponent()));
        } else {
            lines.add(Component.translatable("multiblock.mekanismarmory.power", EnergyDisplay.of(Math.abs(data.lastEnergy)).getTextComponent()));
            addProduction(lines, data);
            if (tile.isPort()) lines.add(Component.translatable(tile.mode().translationKey(tile.kind())));
        }
        return lines;
    }
    private void addProduction(List<Component> lines, ArmoryMultiblockData data) {
        if (tile.kind() == MegastructureKind.FUSION) lines.add(Component.translatable("multiblock.mekanismarmory.catalyst", data.catalystTicks));
        else if (data.kind == MegastructureKind.SYNTHESIS) {
            lines.add(productionRate(data));
            lines.add(Component.translatable("multiblock.mekanismarmory.synthesis.coils",
                  Long.bitCount(data.focusCoilMask()), SynthesisCoils.SLOTS));
        } else if (data.lunar) {
            lines.add(Component.translatable("multiblock.mekanismarmory.parallel.lunar",
                  data.lunarParallel == 0 && data.recipe() != null ? data.lastProduced / data.recipe().product().amount() : data.lunarParallel, ArmoryMultiblockData.LUNAR_MAX_PARALLEL));
            lines.add(Component.translatable("multiblock.mekanismarmory.progress.lunar", data.processTicks(), data.lunarTicks()));
        } else lines.add(Component.translatable("multiblock.mekanismarmory.production", data.lastProduced));
    }
    private boolean choose(int button) {
        if (minecraft == null || minecraft.gameMode == null) return false;
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button); return true;
    }
    @Override protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        renderTitleText(graphics); renderInventoryText(graphics); super.drawForegroundText(graphics, mouseX, mouseY);
    }
}
