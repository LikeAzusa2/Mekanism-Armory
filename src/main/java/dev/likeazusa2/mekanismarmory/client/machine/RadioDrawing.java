package dev.likeazusa2.mekanismarmory.client.machine;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** Small pixel symbols in GUI coordinates. Flow is relative to the device, always drawn on the right. */
public final class RadioDrawing {
    private static final Map<String, ResourceLocation> ICONS = new HashMap<>();
    public static final int IN = 0xFFFFB652, OUT = 0xFF79DEFF, ON = 0xFF82FFB7, OFF = 0xFFADB4B7;

    private RadioDrawing() {}

    public static Component text(String key, Object... args) {
        return Component.translatable("gui.mekanismarmory.radio." + key, args);
    }

    public static void row(GuiGraphics g, int x, int y, int width, int height, boolean selected, boolean hover) {
        if (selected || hover) g.fill(x,y,x+width,y+height,selected ? 0x88507565 : 0x604D5961);
        if (selected) g.fill(x,y,x+2,y+height,ON);
        g.fill(x+2,y+height-1,x+width-2,y+height,0x483E5355);
    }

    public static void icon(GuiGraphics g, String path, int x, int y, int size) {
        var location = ICONS.computeIfAbsent(path, name -> ResourceLocation.fromNamespaceAndPath("mekanism", "gui/" + name + ".png"));
        if ("frequency".equals(path)) {
            // Native antenna is dark ink with transparent margins. Seat it on the metal tab color.
            g.fill(x,y,x+size,y+size,0xFFB2B2B2);
            g.blit(location,x,y,size,size,3,3,12,12,18,18);
        } else g.blit(location, x, y, 0, 0, size, size, size, size);
    }

    public static void arrow(GuiGraphics g, int x, int y, int length, boolean right, int color, long tick) {
        int end = right ? x + length - 1 : x;
        int sign = right ? -1 : 1;
        g.fill(x, y, x + length, y + 1, color);
        for (int i = 1; i <= 3; i++) {
            int px = end + sign * i;
            g.fill(px, y - i, px + 1, y - i + 1, color);
            g.fill(px, y + i, px + 1, y + i + 1, color);
        }
        if (tick >= 0 && length > 10) {
            int phase = (int) ((tick % 20) * (length - 7) / 20);
            int px = right ? x + phase + 2 : end + length - 4 - phase;
            g.fill(px, y - 1, px + 2, y + 2, 0xFFFFFFFF);
        }
    }

    public static void power(GuiGraphics g, int x, int y, boolean on) {
        int c = on ? ON : OFF;
        g.renderOutline(x + 1, y + 3, 9, 7, c);
        g.fill(x + 3, y + 3, x + 8, y + 4, 0xFF414141);
        g.fill(x + 5, y, x + 6, y + 6, c);
    }
}
