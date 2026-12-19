package dev.likeazusa2.mekanismarmory.client.pistol;

import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Inventory preview only. R release requests a server quote on the selected real slot. */
public final class StarMagazineWheel extends Screen {
    private static final int PER_PAGE = 8;
    private static final double TAU = Math.PI * 2;
    private final List<Integer> slots = new ArrayList<>();
    private int page;
    private int selected = -1;

    public StarMagazineWheel() {
        super(Component.translatable("item.mekanismarmory.magazine_star"));
        var player = Minecraft.getInstance().player;
        if (player != null) {
            for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
                if (i >= 36 && i != Inventory.SLOT_OFFHAND) continue;
                ItemStack item = player.getInventory().getItem(i);
                if (PistolState.isMagazine(item) && PistolState.rounds(item) > 0) slots.add(i);
            }
        }
    }

    public int selected() { return selected; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean mouseClicked(double x, double y, int button) { return true; }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        page = Math.floorMod(page + (dy < 0 ? 1 : -1), Math.max(1, Math.ceilDiv(slots.size(), PER_PAGE)));
        selected = -1;
        return true;
    }

    @Override
    public void render(GuiGraphics gui, int mx, int my, float partial) {
        if (minecraft == null || minecraft.player == null) return;
        int cx = width / 2, cy = height / 2;
        int radius = Math.min(92, Math.min(cx, cy) - 18);
        int count = Math.min(PER_PAGE, slots.size() - page * PER_PAGE);
        selected = -1;
        if (count <= 0) {
            gui.drawCenteredString(font, Component.translatable("message.mekanismarmory.pistol.no_spare"), cx, cy - 4, 0xFFFFCC78);
            return;
        }
        double step = TAU / count;
        double offset = Math.atan2(my - cy, mx - cx) + Math.PI * .5 + step / 2;
        if (Math.hypot(mx - cx, my - cy) >= 29) {
            selected = slots.get(page * PER_PAGE + Math.floorMod((int) Math.floor(offset / step), count));
        }
        try (var out = new HoloInk(gui)) {
            out.arc(cx, cy, 0, 28, 0, TAU, 48, 0xC705151C);
            for (int i = 0; i < count; i++) {
                boolean active = selected == slots.get(page * PER_PAGE + i);
                double start = -Math.PI * .5 + (i - .5) * step + .018;
                double end = start + step - .036;
                out.arc(cx, cy, 30, radius, start, end, 64 / count, active ? 0xE21D6668 : 0xC909202D);
                out.arc(cx, cy, radius - 2, radius, start, end, 64 / count, active ? 0xFF71FFEE : 0x993F989A);
            }
        }
        gui.drawCenteredString(font, title, cx, cy - radius - 13, 0xFFCCFCF9);
        gui.drawCenteredString(font, selected == -1 ? Component.translatable("gui.mekanismarmory.pistol.cancel")
              : Component.translatable("gui.mekanismarmory.pistol.slot", selected + 1), cx, cy - 4, 0xFFD4FFFF);
        if (slots.size() > PER_PAGE) {
            gui.drawCenteredString(font, (page + 1) + " / " + Math.ceilDiv(slots.size(), PER_PAGE), cx, cy + radius + 5, 0xFFB3DADA);
        }
        for (int i = 0; i < count; i++) {
            int slot = slots.get(page * PER_PAGE + i);
            ItemStack stack = minecraft.player.getInventory().getItem(slot);
            double angle = i * step - Math.PI * .5;
            int x = cx + (int) Math.round(Math.cos(angle) * (radius + 30) * .5);
            int y = cy + (int) Math.round(Math.sin(angle) * (radius + 30) * .5);
            gui.renderItem(stack, x - 8, y - 10);
            gui.drawCenteredString(font, PistolState.rounds(stack) + "/" + PistolState.CAPACITY, x, y + 7, 0xFFDBFFFA);
        }
    }
}
