package dev.likeazusa2.mekanismarmory.client.horizon;

import static dev.likeazusa2.mekanismarmory.client.horizon.HorizonClient.text;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.likeazusa2.mekanismarmory.common.horizon.HorizonPacket;
import mekanism.client.SpecialColors;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiElement.ButtonBackground;
import mekanism.client.gui.element.GuiInnerScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

final class TerminalScreen extends Screen {
    private static final int CYAN = 0xFF66EBD6;
    private final BlockPos pos;
    private final boolean read;
    private int left, top;

    TerminalScreen(BlockPos pos, boolean read) {
        super(text("station"));
        this.pos = pos;
        this.read = read;
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override protected void init() {
        left = (width - 238) / 2;
        top = (height - 168) / 2;
        addRenderableWidget(new Action(left + 8, read ? "restore" : "archive", "read"));
        addRenderableWidget(new Action(left + 121, "coordinates", "coords"));
    }

    private final class Action extends Button {
        Action(int x, String label, String action) {
            super(x, top + 143, 109, 17, text(label), b -> {
                HorizonPacket.send(action, pos);
                TerminalScreen.this.onClose();
            }, DEFAULT_NARRATION);
        }
        @Override public void renderWidget(GuiGraphics g, int mx, int my, float dt) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            GuiUtils.blitNineSlicedSized(g, ButtonBackground.DEFAULT.getTexture(), getX(), getY(), width, height,
                  20, 4, 200, 20, 0, isHoveredOrFocused() ? 40 : 20, 200, 60);
            int color = SpecialColors.TEXT_ACTIVE_BUTTON.argb();
            renderScrollingString(g, font, getMessage(), getX() + 2, getY(), getX() + width - 2, getY() + height + 1, color);
        }
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        super.renderBackground(g, mx, my, delta);
        GuiUtils.renderBackgroundTexture(g, GuiMekanism.BASE_BACKGROUND, 4, 4, left, top, 238, 168, 256, 256);
        GuiUtils.renderBackgroundTexture(g, GuiInnerScreen.SCREEN, 32, 32, left + 7, top + 20, 224, 119, 256, 256);
        g.drawString(font, title, left + 10, top + 7, 0x404040, false);
        g.drawString(font, "01", left + 215, top + 7, 0x606060, false);
        pair(g, 28, "gravity", Component.literal("0.35 g"), CYAN);
        pair(g, 41, "pressure", Component.literal("0.00 kPa"), CYAN);
        pair(g, 54, "ring", text("offline"), 0xFFF5C77B);
        pair(g, 67, "grid", text("lost"), 0xFFF5C77B);
        pair(g, 80, "signal", text("silent"), 0xFFF5C77B);
        g.fill(left + 15, top + 94, left + 223, top + 95, 0xFF547477);
        g.drawString(font, text("last"), left + 15, top + 100, CYAN, false);
        g.drawString(font, text("line1"), left + 15, top + 113, 0xFFE0E8EB, false);
        g.drawString(font, text("line2"), left + 15, top + 124, 0xFFE0E8EB, false);
    }

    private void pair(GuiGraphics g, int y, String key, Component value, int color) {
        g.drawString(font, text(key), left + 15, top + y, 0xFFE0E8EB, false);
        g.drawString(font, value, left + 223 - font.width(value), top + y, color, false);
    }
}
