package dev.likeazusa2.mekanismarmory.client.multiblock;

import static dev.likeazusa2.mekanismarmory.common.multiblock.StructureClearance.isClear;
import dev.likeazusa2.mekanismarmory.client.codex.BlueprintMesh;
import dev.likeazusa2.mekanismarmory.common.multiblock.CodexPlan;
import java.util.HashSet;
import java.util.Set;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryItems;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** A local, pinned comparison with the selected blueprint. Never requests chunks or places blocks. */
public final class CodexProjection {
    private final ClientLevel level;
    private final CodexPlan plan;
    private BlockPos anchor;
    private final Map<Item, Integer> placed = new HashMap<>();
    private final Map<Item, Integer> wrong = new HashMap<>();
    private final List<BlockPos> obstacles = new ArrayList<>();
    private final Set<BlockPos> empty = new HashSet<>(), missing = new HashSet<>();
    private BlueprintMesh mesh;
    private BlockPos boundsOrigin;
    private AABB bounds;
    private int refresh;
    private boolean visible, ready, unknown;
    private Component title = Component.empty(), detail = Component.empty();
    private ItemStack icon = ItemStack.EMPTY;

    CodexProjection(ClientLevel level, CodexPlan plan) {
        this.level = level;
        this.plan = plan;
    }

    public CodexPlan.Spec spec() { return plan.spec; }
    public boolean same(CodexPlan.Spec spec) { return plan.spec.equals(spec); }
    public int placed(Item item) { return placed.getOrDefault(item, 0); }
    public int wrong(Item item) { return wrong.getOrDefault(item, 0); }
    public boolean unknown() { return unknown; }

    private boolean holding(Minecraft mc) {
        return mc.player.getMainHandItem().is(ArmoryItems.FIELD_CODEX.get()) || mc.player.getOffhandItem().is(ArmoryItems.FIELD_CODEX.get());
    }

    boolean intercept(Minecraft mc, InputEvent.InteractionKeyMappingTriggered event) {
        if (mc.player == null || mc.level != level || !holding(mc) || !event.isUseItem()) return false;
        if (anchor != null && (!mc.player.isShiftKeyDown()
              || !mc.player.getItemInHand(event.getHand()).is(ArmoryItems.FIELD_CODEX.get()))) return false;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (!ready) return false;
        if (mc.player.isShiftKeyDown()) return true;
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            anchor = hit.getBlockPos().relative(hit.getDirection());
            ready = false;
            refresh = 0;
        }
        return false;
    }

    boolean tick(Minecraft mc) {
        if (mc.level != level || mc.player == null || !mc.player.isAlive() || mc.player.isSpectator()) return false;
        if (anchor != null && !anchor.closerToCenterThan(mc.player.position(), 64)) return false;
        if (!mc.options.keyUse.isDown()) ready = true;
        var held = mc.player.getMainHandItem().getItem();
        visible = mc.screen == null && !mc.options.hideGui && (holding(mc) || plan.totals.containsKey(held)
              || plan.totals.containsKey(mc.player.getOffhandItem().getItem()));
        if (anchor == null) return holding(mc);
        if (visible && --refresh <= 0) {
            refresh = 8;
            inspect(held);
        }
        return true;
    }

    private static Component msg(String key, Object... args) {
        return Component.translatable("codex.mekanismarmory.blue." + key, args);
    }

    private void inspect(Item held) {
        placed.clear();
        wrong.clear();
        obstacles.clear();
        empty.clear();
        missing.clear();
        icon = ItemStack.EMPTY;
        var lo = anchor.offset(plan.min);
        var hi = anchor.offset(plan.max);
        boolean outside = level.isOutsideBuildHeight(lo) || level.isOutsideBuildHeight(hi)
              || !level.getWorldBorder().isWithinBounds(lo) || !level.getWorldBorder().isWithinBounds(hi);
        unknown = outside || !level.hasChunksAt(lo, hi);
        if (unknown) {
            title = Component.translatable("hud.mekanismarmory.construction." + (outside ? "outside" : "unloaded"));
            detail = msg("cancel");
            return;
        }
        var pos = new BlockPos.MutableBlockPos();
        int count = 0, lowest = Integer.MAX_VALUE, errors = 0;
        CodexPlan.Cell next = null;
        boolean matching = false;
        for (var c : plan.cells) {
            pos.setWithOffset(anchor, c.pos());
            var state = level.getBlockState(pos);
            var item = c.state().getBlock().asItem();
            if (c.matches(state)) {
                placed.merge(item, 1, Integer::sum);
                count++;
                continue;
            }
            if (!isClear(state)) {
                wrong.merge(item, 1, Integer::sum);
                errors++;
                if (obstacles.size() < 48) obstacles.add(pos.immutable());
            }
            if (isClear(state)) empty.add(c.pos());
            boolean priority = item == held;
            if (matching && !priority) continue;
            if (priority && !matching || pos.getY() < lowest) {
                matching = priority;
                lowest = pos.getY();
                missing.clear();
                next = c;
            }
            if (pos.getY() == lowest && next.state().is(c.state().getBlock()) && isClear(state) && missing.size() < 128) {
                missing.add(c.pos());
            }
        }
        for (var offset : plan.clear) {
            pos.setWithOffset(anchor, offset);
            if (!isClear(level.getBlockState(pos))) {
                errors++;
                if (obstacles.size() < 48) obstacles.add(pos.immutable());
            }
        }
        title = msg("progress", count, plan.cells.size(), errors);
        if (next == null) {
            detail = errors == 0 ? msg("done") : Component.translatable("hud.mekanismarmory.construction.clear");
        } else {
            icon = next.state().getBlock().asItem().getDefaultInstance();
            var name = icon.getHoverName().copy();
            var state = next.state();
            if (next.directional()) {
                name.append(" · ").append(Component.translatable("direction.mekanism." + state.getValue(BlockStateProperties.FACING).getSerializedName()));
            } else if (state.hasProperty(BlockStateProperties.HORIZONTAL_AXIS)) {
                name.append(" · " + state.getValue(BlockStateProperties.HORIZONTAL_AXIS).getSerializedName().toUpperCase(java.util.Locale.ROOT));
            }
            detail = msg("next", lowest - lo.getY() + 1, name, plan.totals.get(icon.getItem()) - placed(icon.getItem()));
        }
    }

    void draw(GuiGraphics g, Minecraft mc) {
        if (!visible) return;
        var hint = anchor == null ? msg("anchor", Component.translatable("direction.mekanism." + plan.spec.front().getSerializedName())) : title;
        var line = anchor == null ? msg("cancel") : detail;
        int w = Math.min(g.guiWidth() - 24, Math.max(mc.font.width(hint), mc.font.width(line)) + 30);
        var text = mc.font.split(line, w - 24);
        g.fill(7, 7, 7 + w, 28 + text.size() * 11, 0xCF111519);
        g.fill(7, 7, 9, 28 + text.size() * 11, 0xFF55FF99);
        g.drawString(mc.font, hint, 12, 11, obstacles.isEmpty() ? 0x55FF99 : 0xFF7755);
        if (!icon.isEmpty()) g.renderItem(icon, 10, 20);
        for (int i = 0; i < text.size(); i++) g.drawString(mc.font, text.get(i), 28, 23 + 11 * i, 0xE4E8E6);
    }

    void render(RenderLevelStageEvent event, Minecraft mc) {
        if (!visible || unknown) return;
        var pos = anchor;
        if (pos == null) {
            if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return;
            pos = hit.getBlockPos().relative(hit.getDirection());
        }
        if (!pos.equals(boundsOrigin)) {
            boundsOrigin = pos.immutable();
            var min = pos.offset(plan.min);
            var max = pos.offset(plan.max);
            bounds = new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
        }
        if (!event.getFrustum().isVisible(bounds)) return;
        var camera = event.getCamera().getPosition();
        var pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        pose.pushPose();
        try {
            pose.translate(pos.getX() - camera.x, pos.getY() - camera.y, pos.getZ() - camera.z);
            if (mesh == null || !mesh.current()) mesh = new BlueprintMesh(plan, 0);
            mesh.project(pose, buffers, anchor != null, empty, missing);
            var lines = buffers.getBuffer(RenderType.lines());
            var lo = plan.min;
            var hi = plan.max;
            LevelRenderer.renderLineBox(pose, lines, lo.getX(), lo.getY(), lo.getZ(), hi.getX()+1, hi.getY()+1, hi.getZ()+1, .35F,.85F,1,.42F);
            if (anchor == null) {
                LevelRenderer.renderLineBox(pose, lines, 0, 0, 0, 1, 1, 1, .32F,1,.62F,1);
            } else {
                for (var p : obstacles) {
                    int x = p.getX()-pos.getX(), y = p.getY()-pos.getY(), z = p.getZ()-pos.getZ();
                    LevelRenderer.renderLineBox(pose, lines, x-.008,y-.008,z-.008,x+1.008,y+1.008,z+1.008,1,.32F,.25F,.9F);
                }
            }
        } finally {
            pose.popPose();
            buffers.endBatch(RenderType.lines());
        }
    }
}
