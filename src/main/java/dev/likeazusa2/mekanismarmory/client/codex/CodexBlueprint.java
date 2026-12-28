package dev.likeazusa2.mekanismarmory.client.codex;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.likeazusa2.mekanismarmory.client.multiblock.ConstructionOverlay;
import dev.likeazusa2.mekanismarmory.common.multiblock.CodexPlan;
import dev.likeazusa2.mekanismarmory.common.multiblock.CodexPlan.Kind;
import dev.likeazusa2.mekanismarmory.common.multiblock.CodexPlan.Spec;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiElement.ButtonBackground;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** A single codex page owns the preview, inventory snapshot, selected variant and drag state. */
public final class CodexBlueprint {
    private final Minecraft mc = Minecraft.getInstance();
    private final Consumer<ItemStack> recipe;
    private CodexPlan plan;
    private BlueprintMesh mesh;
    private List<ItemStack> items;
    private int[] inventory;
    private int x, y, w, h, layer, hover, lastChange;
    private float yaw, pitch, zoom = 1;
    private boolean dragging;
    private Component tip;
    private static final int MINT = 0x55FF99, BLUE = 0x58C8FF, GOLD = 0xF0B040, WHITE = 0xE4E8E6;

    public CodexBlueprint(String node, @Nullable String targetPath, Consumer<ItemStack> recipe) {
        this.recipe = recipe;
        String path = targetPath == null ? "" : targetPath;
        Kind kind = switch (node) {
            case "ch3_distill_rotary" -> path.contains("rotary") ? Kind.ROTOR : Kind.TOWER;
            case "ch3_electrolysis" -> Kind.CELL;
            case "ch4_synthesis" -> Kind.SYNTHESIS;
            case "ch4_condenser" -> Kind.CONDENSER;
            case "ch4_lunar" -> Kind.LUNAR;
            case "ch4_corona" -> Kind.CORONA;
            case "ch4_fusion" -> Kind.FUSION;
            default -> throw new IllegalArgumentException(node);
        };
        Spec pinned = ConstructionOverlay.projection() == null ? null : ConstructionOverlay.projection().spec();
        if (path.isEmpty() && pinned != null && node.equals("ch3_distill_rotary") && pinned.kind() == Kind.ROTOR) kind = Kind.ROTOR;
        select(pinned != null && pinned.kind() == kind ? pinned : new Spec(kind, kind.min,
              path.contains("resonant") || path.contains("focus_coil"), mc.player.getDirection().getOpposite()));
    }

    private void select(Spec spec) {
        plan = new CodexPlan(spec);
        items = plan.totals.keySet().stream().map(item -> item.getDefaultInstance()).toList();
        inventory = new int[items.size()];
        lastChange = Integer.MIN_VALUE;
        yaw = 32 + spec.front().toYRot();
        pitch = 25;
        zoom = 1;
        layer = 0;
        mesh = null;
        dragging = false;
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("codex.mekanismarmory.blue." + key, args);
    }

    private void centered(GuiGraphics g, Component text, int cx, int ty, int max, int color) {
        var line = mc.font.substrByWidth(text, max);
        g.drawString(mc.font, line.getString(), cx - mc.font.width(line)/2, ty, color, false);
    }

    private void button(GuiGraphics g, int left, int top, int width, Component title, int color, Component hint, int mx, int my) {
        boolean over = mx >= left && mx < left + width && my >= top && my < top + 14;
        if (over) tip = hint;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        GuiUtils.blitNineSlicedSized(g, ButtonBackground.DEFAULT.getTexture(), left, top, width, 14,
              20, 4, 200, 20, 0, over ? 40 : 20, 200, 60);
        var line = mc.font.substrByWidth(title, width - 4);
        g.drawString(mc.font, line.getString(), left + (width - mc.font.width(line))/2, top+3, over ? 0xFFFFAB : color, true);
    }

    private void countInventory() {
        var bag = mc.player.getInventory();
        if (bag.getTimesChanged() == lastChange) return;
        lastChange = bag.getTimesChanged();
        for (int i = 0; i < items.size(); i++) inventory[i] = bag.countItem(items.get(i).getItem());
    }

    private boolean inside(double mx, double my) { return mx >= x && mx < x+w && my >= y && my < y+h; }

    public void render(GuiGraphics g, int x, int y, int w, int h, int mx, int my) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        tip = null;
        var spec = plan.spec;
        var kind = spec.kind();
        int base = y + h;
        int frame = h - 68;
        int heading = kind.adjustable() ? w-94 : kind == Kind.SYNTHESIS ? w-66 : w-31;
        boolean swap = kind == Kind.TOWER || kind == Kind.ROTOR;
        var name = label(kind.name().toLowerCase(Locale.ROOT));
        button(g, x, y, heading, name, swap ? BLUE : WHITE, swap ? label("switch") : name, mx, my);
        if (kind.adjustable()) {
            button(g, x+w-93, y, 27, Component.literal("×" + spec.size()), WHITE, label("size", kind.min, kind.max), mx, my);
        }
        if (kind.adjustable() || kind == Kind.SYNTHESIS) {
            var mode = label(kind == Kind.SYNTHESIS ? spec.full() ? "full" : "base" : spec.full() ? "high" : "low");
            button(g, x+w-65, y, 34, mode, GOLD, label("tier"), mx, my);
        }
        button(g, x+w-30, y, 30, Component.translatable("direction.mekanism." + spec.front().getSerializedName()),
              BLUE, label("front"), mx, my);

        g.fill(x, y+15, x+w, base-52, 0xFF101516);
        if (mesh == null || !mesh.current()) mesh = new BlueprintMesh(plan, layer);
        mesh.draw(g, x+w*.5F, y+15+frame*.5F, w, frame, yaw, pitch, zoom);
        if (!dragging && inside(mx, my) && my >= y+15 && my < base-52 && (mx < x+16 || mx >= x+w-16)) tip = label("drag");
        var span = plan.max.subtract(plan.min);
        String dimensions = (spec.front().getAxis() == Direction.Axis.X ? span.getZ()+1 : span.getX()+1)
              + "×" + plan.height() + "×" + (spec.front().getAxis() == Direction.Axis.X ? span.getX()+1 : span.getZ()+1);
        g.pose().pushPose();
        g.pose().translate(x+2, y+17, 160);
        g.pose().scale(.85F,.85F,1);
        g.fill(-1,-1,mc.font.width(dimensions)+1,9,0xAA101516);
        g.drawString(mc.font, dimensions, 0, 0, 0xC2D6D7, false);
        g.pose().popPose();
        int stride = Math.min(22, w/items.size());
        int start = x + (w - stride*items.size())/2;
        hover = my >= base-51 && my < base-32 && mx >= start && mx < start + stride*items.size() ? (mx-start)/stride : -1;
        countInventory();
        var projection = ConstructionOverlay.projection();
        if (projection != null && !projection.same(spec)) projection = null;
        boolean known = projection == null || !projection.unknown();
        int total = 0, have = 0, placed = 0, missing = 0, errors = 0;
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            var item = stack.getItem();
            int amount = plan.totals.get(item);
            int done = projection == null ? 0 : projection.placed(item);
            int wrong = projection == null ? 0 : projection.wrong(item);
            int need = Math.max(0, amount - done - inventory[i]);
            int slot = start + i*stride + (stride-18)/2;
            g.fill(slot, base-51, slot+18, base-33, wrong > 0 ? 0xFFFF6655 : hover == i ? 0xFF55FF99 : 0xFF51575B);
            g.fill(slot+1, base-50, slot+17, base-34, 0xFF25282B);
            g.renderItem(stack, slot+1, base-50);
            String count = String.valueOf(amount);
            g.pose().pushPose();
            g.pose().translate(slot + 18, base - 39, 210);
            g.pose().scale(.72F, .72F, 1);
            g.drawString(mc.font, count, -mc.font.width(count), 0, 0xFFFFFF, true);
            g.pose().popPose();
            if (hover == i) {
                tip = stack.getHoverName().copy().append(" · ").append(label("recipe"));
                if (wrong > 0) tip = tip.copy().append(" · ").append(label("wrong", wrong));
            }
            if (hover < 0 || hover == i) {
                total += amount;
                placed += done;
                have += inventory[i];
                missing += need;
                errors += wrong;
            }
        }
        for (int i = 0; i < 4; i++) {
            int n = switch (i) { case 0 -> total; case 1 -> placed; case 2 -> have; default -> missing; };
            int color = switch (i) { case 0 -> WHITE; case 1 -> errors > 0 ? 0xFF6655 : MINT; case 2 -> BLUE; default -> missing > 0 ? GOLD : MINT; };
            int col = x + i*w/4;
            var caption = label("stat"+i, !known && (i == 1 || i == 3) ? "?" : String.valueOf(n));
            centered(g, caption, col + w/8, base-29, w/4, color);
            if (mx >= col && mx < col+w/4 && my >= base-32 && my < base-15) tip = label("stats");
        }
        button(g, x, base-14, 14, Component.literal("<"), WHITE, label("slice"), mx, my);
        button(g, x+15, base-14, 29, layer == 0 ? label("all") : Component.literal(String.valueOf(layer)), BLUE, label("slice"), mx, my);
        button(g, x+45, base-14, 14, Component.literal(">"), WHITE, label("slice"), mx, my);
        button(g, x+60, base-14, 36, label("rotate"), WHITE, label("drag"), mx, my);
        button(g, x+97, base-14, w-97, label("project"), MINT, label("project_tip"), mx, my);
    }

    public @Nullable Component tooltip() { return tip; }

    private void slice(int step) {
        if (step == 0) zoom = 1;
        layer = step == 0 ? 0 : Math.floorMod(layer + step, plan.height()+1);
        pitch = layer == 0 ? 25 : 65;
        mesh = null;
    }

    public boolean click(double mx, double my, int button) {
        if (!inside(mx,my)) return false;
        if (button == 1) {
            boolean size = plan.spec.kind().adjustable() && mx >= x+w-93 && mx < x+w-66;
            if (my >= y+14 || mx < x+w-30 && !size) return false;
        }
        var spec = plan.spec;
        var kind = spec.kind();
        int step = button == 1 ? -1 : 1;
        if (my < y+14) {
            if (mx >= x+w-30) {
                select(new Spec(kind, spec.size(), spec.full(), step < 0 ? spec.front().getCounterClockWise() : spec.front().getClockWise()));
            } else if (mx >= x+w-65 && (kind.adjustable() || kind == Kind.SYNTHESIS)) {
                select(new Spec(kind, spec.size(), !spec.full(), spec.front()));
            } else if (mx >= x+w-93 && kind.adjustable()) {
                int size = kind.min + Math.floorMod(spec.size()-kind.min+step, kind.max-kind.min+1);
                select(new Spec(kind, size, spec.full(), spec.front()));
            } else if (kind == Kind.ROTOR || kind == Kind.TOWER) {
                select(new Spec(kind == Kind.ROTOR ? Kind.TOWER : Kind.ROTOR, 1, spec.full(), spec.front()));
            }
        } else if (my >= y+h-14) {
            if (mx < x+59) slice(mx < x+15 ? -1 : mx < x+45 ? 0 : 1);
            else if (mx < x+97) yaw += 90 * step;
            else {
                ConstructionOverlay.beginProjection(plan);
                if (mc.screen != null) mc.screen.onClose();
            }
        } else if (my < y+h-52) dragging = button == 0;
        else if (my >= y+h-51 && my < y+h-32) {
            int stride = Math.min(22, w/items.size());
            int start = x + (w - stride*items.size())/2;
            if (mx >= start && mx < start+stride*items.size()) recipe.accept(items.get((int)(mx-start)/stride).copy());
        }
        return true;
    }

    public boolean drag(double dx, double dy) {
        if (!dragging) return false;
        yaw = Mth.wrapDegrees(yaw + (float)dx*1.8F);
        pitch = Mth.clamp(pitch + (float)dy*1.3F, -88, 88);
        return true;
    }

    public void release() { dragging = false; }

    public boolean scroll(double mx, double my, double delta) {
        if (!inside(mx,my) || delta == 0) return false;
        if (net.minecraft.client.gui.screens.Screen.hasControlDown()) {
            zoom = Mth.clamp(zoom + (delta > 0 ? .25F : -.25F), .75F, 3);
        } else slice(delta > 0 ? 1 : -1);
        return true;
    }
}
