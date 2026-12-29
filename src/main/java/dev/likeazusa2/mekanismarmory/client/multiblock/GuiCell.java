package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.CellMenu;
import java.util.List;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalTank;
import mekanism.api.fluid.IExtendedFluidTank;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiBar.IBarInfoHandler;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.button.GuiGasMode;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.button.ToggleButton;
import mekanism.client.gui.element.gauge.GaugeType;
import mekanism.client.gui.element.gauge.GuiChemicalGauge;
import mekanism.client.gui.element.gauge.GuiFluidGauge;
import mekanism.common.capabilities.chemical.VariableCapacityChemicalTank;
import mekanism.common.capabilities.fluid.VariableCapacityFluidTank;
import mekanism.common.util.text.EnergyDisplay;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.fluids.FluidStack;

public final class GuiCell extends GuiMekanism<CellMenu> {
    private final List<IExtendedFluidTank> feed = List.of(VariableCapacityFluidTank.input(() -> menu.tankCapacity(), stack -> true, null));
    private final List<IChemicalTank> tanks = List.of(VariableCapacityChemicalTank.output(() -> menu.tankCapacity(), stack -> true, null),
          VariableCapacityChemicalTank.output(() -> menu.tankCapacity(), stack -> true, null));
    private MekanismButton choose;
    private GuiInnerScreen dimensions;

    public GuiCell(CellMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        dynamicSlots = true;
        imageHeight += CellMenu.EXTRA_HEIGHT;
        inventoryLabelY = imageHeight - 92;
    }

    static MutableComponent text(String key, Object... args) {
        return Component.translatable("electrolysis.armory." + key, args);
    }

    private void send(int id) {
        if (minecraft != null && minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }

    @Override protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new MultiblockMuteButton(this, inventoryLabelY - 8, menu));
        addRenderableWidget(new GuiFluidGauge(feed::getFirst, () -> feed, GaugeType.STANDARD, this, 7, 19) {
            @Override public int getScaledLevel() { return Math.min(getHeight() - 2, super.getScaledLevel()); }
        });
        addRenderableWidget(new GuiInnerScreen(this, 28, 19, 86, 61, this::status).padding(4).spacing(3).textScale(.84F).centerY());
        for (int i = 0; i < 2; i++) {
            int side = i;
            addRenderableWidget(new GuiChemicalGauge(() -> tanks.get(side), () -> tanks, GaugeType.STANDARD, this, 117 + 23 * i, 19) {
                @Override public int getScaledLevel() { return Math.min(getHeight() - 2, super.getScaledLevel()); }
            });
            // Use Mek's mode widget but route clicks through our own validated container.
            addRenderableWidget(new GuiGasMode(this, side == 0 ? 7 : 159, 85, side == 1, () -> menu.mode(side), BlockPos.ZERO, i) {
                // GuiGasMode draws a 69 px label outside its 10 px icon. Treat both as one control.
                @Override public boolean isMouseOver(double x, double y) {
                    int start = getX() - (side == 1 ? 69 : 0);
                    return active && visible && x >= start && x < start + getWidth() + 69
                          && y >= getY() && y < getY() + getHeight();
                }
                @Override public boolean keyPressed(int key, int scan, int modifiers) {
                    if (!active || !visible || !isFocused() || !net.minecraft.client.gui.navigation.CommonInputs.selected(key)) return false;
                    send(side);
                    return true;
                }
                @Override public void onClick(double x, double y, int button) { if (button == 0) send(side); }
                @Override public void updateTooltip(int mx, int my) {
                    setTooltip(Tooltip.create(text("port." + (side + 2)).append(" · ").append(menu.mode(side).getTextComponent())));
                }
            });
        }
        addRenderableWidget(new GuiVerticalPowerBar(this, new IBarInfoHandler() {
            @Override public Component getTooltip() { return EnergyDisplay.of(menu.energy(), menu.energyCapacity()).getTextComponent(); }
            @Override public double getLevel() { return Math.min(1D, (double) menu.energy() / menu.energyCapacity()); }
        }, 163, 19, 61));
        dimensions = addRenderableWidget(new GuiInnerScreen(this, 7, 100, 141, 18,
              () -> List.of(menu.length() == 0 ? text("status.0") : size())));
        choose = addRenderableWidget(new MekanismButton(this, 7, 100, 141, 18, text("recipes"), (el,x,y) -> {
            if (menu.canChoose() && menu.getCarried().isEmpty()) addWindow(new GuiCellPicker(this, menu));
            return true;
        }, null));
        addRenderableWidget(new ToggleButton(this, 151, 100, () -> !menu.paused(), (el,x,y) -> {
            send(2);
            return true;
        }) {
            @Override public void updateTooltip(int x, int y) {
                setTooltip(Tooltip.create(text(menu.paused() ? "resume" : "pause")));
            }
        });
    }

    private Component size() { return text("size", menu.length(), Math.max(0, menu.length() - 2) * 6); }

    // A data pack or addon may have no translation in the current locale.
    static Component name(ChemicalStack stack) {
        if (stack.isEmpty()) return Component.literal("—");
        if (I18n.exists(stack.getTranslationKey())) return stack.getTextComponent();
        return Component.literal(stack.getTypeRegistryName().getPath().replace('_', ' '));
    }

    private Component feedName() {
        if (menu.amount() == 0) return text("empty");
        var label = menu.input().getHoverName();
        if (label.getContents() instanceof TranslatableContents t && !I18n.exists(t.getKey())) {
            return Component.literal(BuiltInRegistries.FLUID.getKey(menu.input().getFluid()).getPath().replace('_', ' '));
        }
        return label;
    }

    private Component side(int i) {
        var stack = menu.product(i);
        return text("side." + i, name(stack));
    }

    private List<Component> status() {
        if (menu.length() == 0) return List.of(feedName(), side(0), side(1));
        var state = text("status." + menu.status()).withStyle(menu.status() == 8 ? ChatFormatting.GREEN : ChatFormatting.GOLD);
        return List.of(feedName(), side(0), side(1), state);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        var tank = feed.getFirst();
        if (tank.getFluidAmount() != menu.amount() || menu.amount() > 0 && !FluidStack.isSameFluidSameComponents(tank.getFluid(), menu.input())) {
            tank.setStack(menu.input().copyWithAmount(menu.amount()));
        }
        for (int i = 0; i < 2; i++) {
            var out = tanks.get(i);
            if (out.getStored() != menu.stored(i) || menu.stored(i) > 0 && out.getStack().getChemical() != menu.product(i).getChemical()) {
                out.setStackUnchecked(menu.product(i).copyWithAmount(menu.stored(i)));
            }
        }
        choose.visible = choose.active = menu.canChoose();
        dimensions.visible = !choose.visible;
        if (choose.visible) choose.setMessage(text("recipes").append(" · ").append(size()));
        super.render(g, mx, my, partial);
    }

    @Override protected void drawForegroundText(GuiGraphics g, int mx, int my) {
        renderTitleText(g);
        renderInventoryText(g);
        super.drawForegroundText(g, mx, my);
    }
}
