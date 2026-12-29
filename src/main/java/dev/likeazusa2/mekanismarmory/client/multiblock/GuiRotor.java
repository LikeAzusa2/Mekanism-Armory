package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.RotorMenu;
import java.util.List;
import mekanism.api.chemical.IChemicalTank;
import mekanism.api.fluid.IExtendedFluidTank;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.bar.GuiBar.IBarInfoHandler;
import mekanism.client.gui.element.bar.GuiVerticalPowerBar;
import mekanism.client.gui.element.button.MekanismButton;
import mekanism.client.gui.element.button.ToggleButton;
import mekanism.client.gui.element.gauge.GaugeType;
import mekanism.client.gui.element.gauge.GuiChemicalGauge;
import mekanism.client.gui.element.gauge.GuiFluidGauge;
import mekanism.common.MekanismLang;
import mekanism.common.capabilities.chemical.VariableCapacityChemicalTank;
import mekanism.common.capabilities.fluid.VariableCapacityFluidTank;
import mekanism.common.util.text.EnergyDisplay;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.fluids.FluidStack;

public final class GuiRotor extends GuiMekanism<RotorMenu> {
    private final List<IExtendedFluidTank> fluids = List.of(VariableCapacityFluidTank.input(() -> menu.tankCapacity(), stack -> true, null));
    private final List<IChemicalTank> chemicals = List.of(VariableCapacityChemicalTank.output(() -> menu.tankCapacity(), stack -> true, null));
    private MekanismButton choose;
    private GuiInnerScreen size;

    public GuiRotor(RotorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        dynamicSlots = true;
        imageHeight += RotorMenu.EXTRA_HEIGHT;
        inventoryLabelY = imageHeight - 92;
    }

    static MutableComponent text(String key, Object... args) {
        return Component.translatable("rotary.armory." + key, args);
    }

    private void send(int id) {
        if (minecraft != null && minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }

    @Override protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new MultiblockMuteButton(this, inventoryLabelY - 8, menu));
        addRenderableWidget(new GuiFluidGauge(fluids::getFirst, () -> fluids, GaugeType.STANDARD, this, 7, 19) {
            @Override public int getScaledLevel() { return Math.min(getHeight() - 2, super.getScaledLevel()); }
        });
        addRenderableWidget(new GuiInnerScreen(this, 28, 19, 110, 61, this::status).padding(4).spacing(3).textScale(.84F).centerY());
        addRenderableWidget(new GuiChemicalGauge(chemicals::getFirst, () -> chemicals, GaugeType.STANDARD, this, 141, 19) {
            @Override public int getScaledLevel() { return Math.min(getHeight() - 2, super.getScaledLevel()); }
        });
        addRenderableWidget(new GuiVerticalPowerBar(this, new IBarInfoHandler() {
            @Override public Component getTooltip() { return EnergyDisplay.of(menu.energy(), menu.energyCapacity()).getTextComponent(); }
            @Override public double getLevel() { return Math.min(1D, (double) menu.energy() / menu.energyCapacity()); }
        }, 163, 19, 61));
        // Mekanism's rotary toggle is on in fluid-to-chemical mode.
        addRenderableWidget(new ToggleButton(this, 7, 82, () -> !menu.condensing(), (el,x,y) -> {
            send(0);
            return true;
        })).setTooltip(MekanismLang.CONDENSENTRATOR_TOGGLE);
        addRenderableWidget(new GuiInnerScreen(this, 28, 82, 120, 18, () -> List.of(direction())));
        addRenderableWidget(new ToggleButton(this, 151, 82, () -> !menu.paused(), (el,x,y) -> {
            send(1);
            return true;
        }) {
            @Override public void updateTooltip(int x, int y) {
                setTooltip(Tooltip.create(text(menu.paused() ? "resume" : "pause")));
            }
        });
        size = addRenderableWidget(new GuiInnerScreen(this, 7, 102, 162, 17,
              () -> List.of(parts())));
        choose = addRenderableWidget(new MekanismButton(this, 7, 102, 162, 17, text("recipes"), (el,x,y) -> {
            if (menu.canChoose() && menu.getCarried().isEmpty()) addWindow(new GuiRotorPicker(this, menu));
            return true;
        }, null) {
            @Override public void updateTooltip(int x, int y) {
                setTooltip(Tooltip.create(parts()));
            }
        });
    }

    private Component parts() { return text("parts", 24 * menu.rings() - menu.strong(), menu.strong()); }
    private Component direction() { return text(menu.condensing() ? "condense" : "evaporate"); }

    private List<Component> status() {
        if (menu.rings() == 0) return List.of(text("status.0"));
        var state = text("status." + menu.status()).withStyle(menu.status() == 8 ? ChatFormatting.GREEN : ChatFormatting.GOLD);
        return List.of(text("rings", menu.rings()), text("rate", menu.rate()), text("limit", menu.capacity()), state);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        var tank = fluids.getFirst();
        if (tank.getFluidAmount() != menu.stored(0) || menu.stored(0) > 0 && !FluidStack.isSameFluidSameComponents(tank.getFluid(), menu.fluid())) {
            tank.setStack(menu.fluid().copyWithAmount(menu.stored(0)));
        }
        var out = chemicals.getFirst();
        if (out.getStored() != menu.stored(1) || menu.stored(1) > 0 && out.getStack().getChemical() != menu.gas().getChemical()) {
            out.setStackUnchecked(menu.gas().copyWithAmount(menu.stored(1)));
        }
        choose.visible = choose.active = menu.canChoose();
        size.visible = !choose.visible;
        super.render(g, mx, my, partial);
    }

    @Override protected void drawForegroundText(GuiGraphics g, int mx, int my) {
        renderTitleText(g);
        renderInventoryText(g);
    }
}
