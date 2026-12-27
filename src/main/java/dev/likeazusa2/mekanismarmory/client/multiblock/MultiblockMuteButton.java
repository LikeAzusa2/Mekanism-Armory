package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingMenu;
import java.util.function.BooleanSupplier;
import mekanism.client.gui.IGuiWrapper;
import mekanism.client.gui.element.button.MekanismButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

final class MultiblockMuteButton extends MekanismButton {
    private static final Component MUTE = Component.translatable("multiblock.mekanismarmory.mute");
    private static final Component UNMUTE = Component.translatable("multiblock.mekanismarmory.unmute");
    private final BooleanSupplier muted;

    MultiblockMuteButton(IGuiWrapper gui, int y, ProcessingMenu<?> menu) {
        this(gui, y, menu::muted, menu.containerId, ProcessingMenu.TOGGLE_MUTE);
    }

    MultiblockMuteButton(IGuiWrapper gui, int y, BooleanSupplier muted, int containerId, int button) {
        super(gui, 90, y, 79, 16, MUTE, (element, mx, my) -> {
            var gameMode = Minecraft.getInstance().gameMode;
            if (gameMode == null) return false;
            gameMode.handleInventoryButtonClick(containerId, button);
            return true;
        });
        this.muted = muted;
        setTooltip(Tooltip.create(Component.translatable("multiblock.mekanismarmory.mute_hint")));
    }

    @Override public Component getMessage() { return muted.getAsBoolean() ? UNMUTE : MUTE; }
}
