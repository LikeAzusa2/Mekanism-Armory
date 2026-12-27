package dev.likeazusa2.mekanismarmory.client.machine;

import com.mojang.blaze3d.systems.RenderSystem;
import mekanism.client.SpecialColors;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiElement.ButtonBackground;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** Mekanism nine-slice and color atlas for client-only screens without a container. */
class GuiPipelineButton extends Button {
    private int accent;
    private ResourceLocation icon;
    private int size;
    private Boolean tab;

    GuiPipelineButton(int x, int y, int width, int height, Component text, Runnable onPress) {
        super(x, y, width, height, text, b -> onPress.run(), DEFAULT_NARRATION);
    }

    GuiPipelineButton accent(int color) {
        accent = color;
        return this;
    }

    GuiPipelineButton icon(String path, int pixels) {
        icon = ResourceLocation.fromNamespaceAndPath("mekanism", "gui/" + path + ".png");
        size = pixels;
        return this;
    }

    GuiPipelineButton tab(boolean left) {
        tab = left;
        return this;
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        int x = getX(), y = getY();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (tab == null) {
            int state = active ? (isHoveredOrFocused() ? 2 : 1) : 0;
            GuiUtils.blitNineSlicedSized(graphics, ButtonBackground.DEFAULT.getTexture(), x, y, width, height,
                  20, 4, 200, 20, 0, state * 20, 200, 60);
        } else {
            GuiUtils.blitNineSlicedSized(graphics, ResourceLocation.fromNamespaceAndPath("mekanism",
                  tab ? "gui/holder_left.png" : "gui/holder_right.png"), x, y, width, height, 4, 26, 9, 0, 0, 26, 9);
            if (isHoveredOrFocused()) graphics.fill(x + 3, y + 3, x + width - 3, y + height - 3, 0x508ACBFF);
        }
        if (accent != 0) graphics.fill(x + 3, y + height - (height <= 18 ? 3 : 4), x + width - 3, y + height - 2, accent);
        if (icon != null) {
            graphics.blit(icon, x + (width - size) / 2, y + (height - size) / 2, 0, 0, size, size, size, size);
        } else {
            var font = Minecraft.getInstance().font;
            int color = (active ? SpecialColors.TEXT_ACTIVE_BUTTON : SpecialColors.TEXT_INACTIVE_BUTTON).argb();
            renderScrollingString(graphics, font, getMessage(), x + 2, y, x + width - 2, y + height + 1, color);
        }
    }
}
