package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.DistillationRoutes.Product;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Tower;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.TowerMenu;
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
import mekanism.client.render.MekanismRenderer;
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

public final class GuiTower extends GuiMekanism<TowerMenu> {
    private final List<IExtendedFluidTank> liquids = List.of(VariableCapacityFluidTank.input(() -> menu.tankCapacity(), stack -> true, null),
          VariableCapacityFluidTank.input(() -> menu.tankCapacity(), stack -> true, null),
          VariableCapacityFluidTank.input(() -> menu.tankCapacity(), stack -> true, null),
          VariableCapacityFluidTank.input(() -> menu.tankCapacity(), stack -> true, null));
    private final List<IChemicalTank> chemicals = List.of(VariableCapacityChemicalTank.output(() -> menu.tankCapacity(), stack -> true, null),
          VariableCapacityChemicalTank.output(() -> menu.tankCapacity(), stack -> true, null),
          VariableCapacityChemicalTank.output(() -> menu.tankCapacity(), stack -> true, null));
    private final GuiFluidGauge[] fluidGauges = new GuiFluidGauge[3];
    private final GuiChemicalGauge[] gasGauges = new GuiChemicalGauge[3];
    private final ToggleButton[] toggles = new ToggleButton[3];
    private int page;

    public GuiTower(TowerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        dynamicSlots = true;
        imageHeight += TowerMenu.EXTRA_HEIGHT;
        inventoryLabelY = imageHeight - 92;
    }

    static MutableComponent text(String key, Object... args) {
        return Component.translatable("distillation.armory." + key, args);
    }

    private int slot(int column) { return page * 3 + column; }

    static Component name(Product p) {
        if (p.empty()) return text("empty");
        if (p.gas() && p.chemical().is(mekanism.common.registries.MekanismChemicals.LITHIUM)) return text("product.2");
        if (p.fluid().getFluid() == mekanism.common.registries.MekanismFluids.LITHIUM.get()) return text("product.1");
        return p.name();
    }

    @Override protected void addGuiElements() {
        super.addGuiElements();
        addRenderableWidget(new MultiblockMuteButton(this, inventoryLabelY - 8, menu));
        addRenderableWidget(new GuiFluidGauge(() -> liquids.getFirst(), () -> liquids, GaugeType.STANDARD, this, 7, 19) {
            @Override public int getScaledLevel() { return Math.min(getHeight() - 2, super.getScaledLevel()); }
        });
        addRenderableWidget(new GuiInnerScreen(this, 28, 19, 69, 61, this::status)
              .padding(4).spacing(3).textScale(.84F).centerY());
        addRenderableWidget(new GuiInnerScreen(this, 7, 84, 90, 18, () -> List.of(menu.value(0) == 0 ?
              text("unformed") : text("layers", menu.value(0)))));
        for (int i = 0; i < 3; i++) addColumn(i, 100 + 21 * i);
        addRenderableWidget(new GuiVerticalPowerBar(this, new IBarInfoHandler() {
            @Override public Component getTooltip() { return EnergyDisplay.of(menu.value(5), menu.energyCapacity()).getTextComponent(); }
            @Override public double getLevel() { return Math.min(1D, (double) menu.value(5) / menu.energyCapacity()); }
        }, 163, 19, 61));
        addRenderableWidget(new MekanismButton(this, 7, 105, 18, 16, Component.literal("◀"), (b,x,y) -> {
            page = (page + 2) % 3;
            return true;
        }));
        addRenderableWidget(new GuiInnerScreen(this, 28, 105, 120, 16,
              () -> List.of(text("page", slot(0) + 1, slot(2) + 1, page + 1))).padding(3));
        addRenderableWidget(new MekanismButton(this, 151, 105, 18, 16, Component.literal("▶"), (b,x,y) -> {
            page = (page + 1) % 3;
            return true;
        }));
    }

    private void addColumn(int col, int x) {
        fluidGauges[col] = addRenderableWidget(new GuiFluidGauge(() -> liquids.get(col + 1), () -> liquids,
              GaugeType.STANDARD, this, x, 19) {
            @Override public int getScaledLevel() { return Math.min(getHeight() - 2, super.getScaledLevel()); }
            @Override public void onClick(double mx, double my, int button) { pick(col); }
            @Override public void renderContents(GuiGraphics g) {
                super.renderContents(g);
                emptyIcon(g, col, relativeX, relativeY);
            }
            @Override public List<Component> getTooltipText() { return info(col); }
        });
        gasGauges[col] = addRenderableWidget(new GuiChemicalGauge(() -> chemicals.get(col), () -> chemicals,
              GaugeType.STANDARD, this, x, 19) {
            @Override public int getScaledLevel() { return Math.min(getHeight() - 2, super.getScaledLevel()); }
            @Override public void onClick(double mx, double my, int button) { pick(col); }
            @Override public void renderContents(GuiGraphics g) {
                super.renderContents(g);
                emptyIcon(g, col, relativeX, relativeY);
            }
            @Override public List<Component> getTooltipText() { return info(col); }
        });
        toggles[col] = addRenderableWidget(new ToggleButton(this, x, 84, () -> enabled(slot(col)), (el, mx, my) -> {
            if (minecraft == null || minecraft.gameMode == null) return false;
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, slot(col));
            return true;
        }) {
            @Override public void updateTooltip(int mx, int my) {
                int id = slot(col);
                setTooltip(Tooltip.create(text(enabled(id) ? "disable" : "enable", name(menu.product(id)))));
            }
        });
    }

    private void pick(int col) {
        int id = slot(col);
        if (menu.value(6 + id) == 0 && menu.getCarried().isEmpty()) addWindow(new GuiTowerPicker(this, menu, id));
    }

    private List<Component> info(int col) {
        int id = slot(col);
        var label = text("outlet", id + 1, name(menu.product(id)));
        if (menu.value(6 + id) == 0) return List.of(label, text("choose"));
        return List.of(label, Component.literal(menu.value(6 + id) + " / " + menu.tankCapacity() + " mB"), text("locked"));
    }

    private void emptyIcon(GuiGraphics g, int col, int x, int y) {
        int id = slot(col);
        if (menu.value(6 + id) != 0) return;
        var product = menu.product(id);
        if (product.empty()) g.drawCenteredString(font, "+", x + 9, y + 26, 0xFFFFFF);
        else icon(g, product, x + 3, y + 24);
    }

    static void icon(GuiGraphics g, Product p, int x, int y) {
        var sprite = p.gas() ? MekanismRenderer.getChemicalTexture(p.chemical()) :
              MekanismRenderer.getFluidTexture(p.fluid(), MekanismRenderer.FluidTextureType.STILL);
        if (sprite == null) return;
        MekanismRenderer.color(g, p.gas() ? MekanismRenderer.getColorARGB(p.chemical(), 1) :
              MekanismRenderer.getColorARGB(p.fluid()));
        g.blit(x, y, 0, 12, 12, sprite);
        MekanismRenderer.resetColor(g);
    }

    private boolean enabled(int route) { return (menu.value(1) & 1 << route) != 0; }

    private Component line(int id) {
        var product = menu.product(id);
        if (product.empty()) return text("outlet", id + 1, text("empty")).withStyle(ChatFormatting.GRAY);
        String status = !enabled(id) ? "off" : (menu.value(3) & 1 << (id + Tower.SLOTS)) != 0 ? "full"
              : (menu.value(2) & 1 << id) != 0 ? "running" : (menu.value(3) & 1 << id) != 0 ? "feed" : "idle";
        var color = switch (status) {
            case "running" -> ChatFormatting.GREEN;
            case "full", "feed" -> ChatFormatting.GOLD;
            default -> ChatFormatting.GRAY;
        };
        return name(product).copy().append(" ").append(text(status).withStyle(color));
    }

    private List<Component> status() {
        Component input;
        if (menu.value(0) == 0) input = text("unformed");
        else if (menu.value(1) == 0) input = Component.translatable("multiblock.mekanismarmory.status.disabled");
        else if (menu.value(4) == 0) input = Component.translatable("multiblock.mekanismarmory.status.no_fuel");
        else if (menu.value(5) < Tower.JOULES && menu.value(2) == 0) input = Component.translatable("multiblock.mekanismarmory.status.no_power");
        else input = text("input", menu.input().getHoverName());
        return List.of(input, line(slot(0)), line(slot(1)), line(slot(2)));
    }

    private static void show(IExtendedFluidTank tank, FluidStack type, int amount) {
        if (tank.getFluidAmount() != amount || amount > 0 && !FluidStack.isSameFluidSameComponents(tank.getFluid(), type)) {
            tank.setStack(type.copyWithAmount(amount));
        }
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        show(liquids.getFirst(), menu.input(), menu.value(4));
        for (int i = 0; i < 3; i++) {
            int id = slot(i);
            var p = menu.product(id);
            int amount = menu.value(6 + id);
            gasGauges[i].visible = p.gas();
            fluidGauges[i].visible = !p.gas();
            toggles[i].active = !p.empty();
            if (p.gas()) {
                var tank = chemicals.get(i);
                if (tank.getStored() != amount || amount > 0 && tank.getStack().getChemical() != p.chemical().getChemical()) {
                    tank.setStackUnchecked(p.chemical().copyWithAmount(amount));
                }
            } else show(liquids.get(i + 1), p.fluid(), amount);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        renderTitleText(graphics);
        renderInventoryText(graphics);
        super.drawForegroundText(graphics, mouseX, mouseY);
    }
}
