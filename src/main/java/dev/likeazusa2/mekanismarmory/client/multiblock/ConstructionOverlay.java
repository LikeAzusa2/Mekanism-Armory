package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockTile;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryPortMode;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryStructureBlock;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.multiblock.CodexPlan;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructureGuide;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructureGuide.Issue;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructureGuide.Problem;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructureGuide.Report;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructureGuide.Status;
import dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import java.util.Comparator;
import java.util.List;
import mekanism.common.item.ItemConfigurator;
import mekanism.generators.common.registries.GeneratorsBlocks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector4f;

/** An opt-in configurator view. No extra packets, placement, world tickets or per-frame structure scans. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class ConstructionOverlay {
    private static @Nullable ConstructionOverlay active;
    private static @Nullable CodexProjection codex;
    private static boolean consumingUse;

    public static void beginProjection(CodexPlan plan) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        active = null;
        codex = new CodexProjection(level, plan);
    }

    public static @Nullable CodexProjection projection() { return codex; }

    @SubscribeEvent
    public static void pinProjection(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) return;
        if (consumingUse) {
            event.setCanceled(true);
            event.setSwingHand(false);
        } else if (codex != null) {
            if (codex.intercept(Minecraft.getInstance(), event)) codex = null;
            consumingUse = event.isCanceled();
        }
    }

    private static boolean pressed;
    private static @Nullable Component prompt;

    private final ClientLevel level;
    private final BlockPos anchor;
    private final ArmoryMegastructures.Part part;
    private final StructureGuide guide;
    private @Nullable Report report;
    private @Nullable Issue next;
    private @Nullable StructurePart held;
    private List<Issue> layer = List.of();
    private List<Issue> obstacles = List.of();
    private int refresh, finishedTicks;
    private final Vector4f marker = new Vector4f();
    private boolean obscured;
    private ItemStack icon = ItemStack.EMPTY;
    private Component detail = Component.empty();
    private Component position = Component.empty();

    private ConstructionOverlay(ClientLevel level, ArmoryStructureBlock block, BlockHitResult hit) {
        this.level = level;
        anchor = hit.getBlockPos().immutable();
        part = block.part;
        var face = hit.getDirection();
        guide = StructureGuide.locate(level, part, anchor,
              face.getAxis().isHorizontal() ? face : Minecraft.getInstance().player.getDirection().getOpposite(),
              dev.likeazusa2.mekanismarmory.common.multiblock.LunarArray.segment(Minecraft.getInstance().player.getOffhandItem()));
    }

    private static boolean configurator(ItemStack stack) {
        return stack.getItem() instanceof ItemConfigurator tool && tool.getMode(stack).isConfigurating();
    }

    private static @Nullable ArmoryStructureBlock target(ClientLevel level, BlockPos pos, ItemStack offhand) {
        if (!(level.getBlockState(pos).getBlock() instanceof ArmoryStructureBlock block)) return null;
        if (block.part.role == StructurePart.CORE) return block;
        if ((block.part.role != StructurePart.CONTROLLER && block.part.role != StructurePart.CASING) || !(level.getBlockEntity(pos) instanceof ArmoryMultiblockTile tile)) return null;
        if (!tile.getMultiblock().isFormed()) return block;
        // Opt into a retrofit on a closed array without intercepting normal controller interaction.
        return block.part.family.kind == MegastructureKind.SYNTHESIS && (active != null && active.level == level && active.anchor.equals(pos)
              || offhand.is(block.part.family.get(StructurePart.FOCUS_COIL).block.asItem())) ? block : null;
    }

    @SubscribeEvent
    public static void interact(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getLevel() instanceof ClientLevel level) || event.getEntity() != Minecraft.getInstance().player
              || event.getEntity().isSpectator() || !event.getEntity().isShiftKeyDown() || !configurator(event.getItemStack())) return;
        var block = target(level, event.getPos(), event.getEntity().getOffhandItem());
        if (block == null) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (pressed) return;
        pressed = true;
        codex = null;
        active = active != null && active.anchor.equals(event.getPos()) && active.level == level
              ? null : new ConstructionOverlay(level, block, event.getHitVec());
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (!mc.options.keyUse.isDown()) pressed = consumingUse = false;
        if (codex != null && !codex.tick(mc)) codex = null;
        prompt = null;
        if (player == null || mc.level == null || !player.isAlive() || player.isSpectator()) {
            active = null;
            return;
        }
        if (active != null && (active.level != mc.level || !active.anchor.closerToCenterThan(player.position(), 48)
              || !mc.level.hasChunkAt(active.anchor) || !mc.level.getBlockState(active.anchor).is(active.part.block.get()))) active = null;
        var main = player.getMainHandItem();
        var off = player.getOffhandItem();
        boolean tool = configurator(main) || configurator(off);
        if (active == null) {
            if (tool && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
                var pos = hit.getBlockPos();
                if (target(mc.level, pos, off) != null) {
                    prompt = text("hint", mc.options.keyShift.getTranslatedKeyMessage(), mc.options.keyUse.getTranslatedKeyMessage());
                } else if (mc.level.getBlockEntity(pos) instanceof ArmoryMultiblockTile tile && tile.isPort()
                      && tile.getMultiblock().isFormed()) {
                    var kind = tile.kind();
                    prompt = text("port", tile.mode().label(kind),
                          mc.options.keyShift.getTranslatedKeyMessage(), mc.options.keyUse.getTranslatedKeyMessage(),
                          tile.mode().next(kind).label(kind));
                }
            }
            return;
        }
        var held = active.role(main);
        if (held == null) held = active.role(off);
        if (mc.screen != null || mc.options.hideGui || !tool && held == null) {
            active.report = null;
            return;
        }
        if (active.report == null || active.held != held || --active.refresh <= 0) active.update(held, player.position());
        if (active.report.complete() && active.report.optional().isEmpty() && ++active.finishedTicks >= 45) active = null;
    }

    private @Nullable StructurePart role(ItemStack stack) {
        if (guide.corona() != null && stack.is(GeneratorsBlocks.REACTOR_GLASS.asItem())) return StructurePart.GLASS;
        return stack.getItem() instanceof BlockItem item && item.getBlock() instanceof ArmoryStructureBlock block
              && block.part.family == part.family ? block.part.role : null;
    }

    private int priority(Issue issue) {
        if (held != null && issue.accepts(held)) {
            // Recommend a reachable port alongside the controller before offering floor and roof positions.
            if (held == StructurePart.PORT && guide.frontRow(issue.pos())) return -1;
            return issue.required() == held ? 0 : 1;
        }
        if (issue.problem() != Problem.MISSING) return 2;
        // Keep the sparse generator build bottom-up, including the two separate ring walls.
        if (guide.corona() != null) return 3;
        return switch (issue.required()) {
            case CASING -> 3;
            case CONTROLLER -> 4;
            case GLASS -> 6;
            default -> 5;
        };
    }

    private void update(@Nullable StructurePart held, Vec3 player) {
        this.held = held;
        refresh = 5;
        report = guide.inspect(level, held);
        if (!report.complete() || !report.optional().isEmpty()) finishedTicks = 0;
        var candidates = report.optional().isEmpty() ? report.issues() : report.optional();
        next = candidates.stream().min(Comparator.comparingInt(this::priority)
              .thenComparingInt(i -> i.pos().getY()).thenComparingDouble(i -> i.pos().distToCenterSqr(player))).orElse(null);
        if (next == null) {
            layer = List.of();
            obstacles = List.of();
            icon = part.block.asItem().getDefaultInstance();
            int recommended = ArmoryPortMode.modes(guide.kind()).size();
            detail = switch (report.status()) {
                case OUTSIDE -> text("outside");
                case UNLOADED -> text("unloaded");
                case LOADED -> report.ports() < recommended ? text("ports", recommended) : text("complete");
            };
            position = Component.empty();
            return;
        }
        var pos = next.pos();
        // Closed shells can hide an internal problem. Mark its location without revealing hidden block identities.
        obscured = false;
        if (next.problem() != Problem.MISSING || next.required().internal) {
            var eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            if (eye.closerThan(pos.getCenter(), 64) && level.hasChunksAt(BlockPos.containing(eye), pos)) {
                var hit = level.clip(new ClipContext(eye, pos.getCenter(), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE,
                      Minecraft.getInstance().player));
                obscured = hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(pos);
            }
        }
        var matching = candidates.stream().filter(i -> i.required() == next.required() && i.problem() == next.problem()).toList();
        boolean frontRow = held == StructurePart.PORT && guide.frontRow(pos);
        layer = matching.stream().filter(i -> i.pos().getY() == pos.getY() && (!frontRow || guide.frontRow(i.pos()))).toList();
        // Show obstructions even when the player is following a different held block.
        obstacles = guide.corona() == null && report.optional().isEmpty() ? List.of() : report.issues().stream()
              .filter(i -> i.problem() != Problem.MISSING && !layer.contains(i)).limit(32).toList();
        int remaining = matching.size();
        var role = next.required();
        if (next.flexibleWall() && held != null && next.accepts(held)) role = held;
        icon = role == null ? Items.IRON_PICKAXE.getDefaultInstance()
              : role == StructurePart.GLASS && guide.corona() != null ? GeneratorsBlocks.REACTOR_GLASS.asItem().getDefaultInstance()
              : part.family.get(role).block.asItem().getDefaultInstance();
        Component name = next.flexibleWall() ? text("wall") : icon.getHoverName();
        detail = switch (next.problem()) {
            case MISSING -> {
                if (role == StructurePart.FOCUS_COIL) yield text("optional", name, remaining);
                if (guide.corona() != null && role == StructurePart.PORT) {
                    yield text("corona_port", name, remaining, guide.corona().suggestedMode(pos).label(guide.kind()));
                }
                yield next.flexibleWall() && held == StructurePart.PORT
                      ? text("port_count", report.ports(), ArmoryPortMode.modes(guide.kind()).size())
                      : text("place", name, remaining);
            }
            case REPLACE -> text("replace", name);
            case TURN -> text("turn", name);
            case CLEAR -> text("clear");
            case DUPLICATE -> text("duplicate");
        };
        var coordinates = text("layer", pos.getY() - guide.min().getY() + 1, guide.height(), pos.toShortString());
        position = next.facing() == null ? coordinates : text("facing", coordinates,
              Component.translatable("direction.mekanism." + next.facing().getSerializedName()));
    }

    private static Component text(String suffix, Object... args) {
        return Component.translatable("hud.mekanismarmory.construction." + suffix, args);
    }

    private static boolean visible(Minecraft mc) {
        return mc.screen == null && !mc.options.hideGui && !mc.getDebugOverlay().showDebugScreen() && mc.getCameraEntity() == mc.player;
    }

    @SubscribeEvent
    public static void overlay(RenderGuiLayerEvent.Pre event) {
        if (!event.getName().equals(VanillaGuiLayers.CROSSHAIR) || active == null && prompt == null && codex == null) return;
        var mc = Minecraft.getInstance();
        if (!visible(mc)) return;
        GuiGraphics gui = event.getGuiGraphics();
        if (codex != null) codex.draw(gui, mc);
        else if (active != null && active.report != null) active.draw(gui, mc);
        else if (prompt != null) {
            int w = Math.min(mc.font.width(prompt), gui.guiWidth() - 24);
            var lines = mc.font.split(prompt, w + 1);
            gui.fill(6, 6, w + 16, 12 + lines.size() * 11, 0xBA090D10);
            for (int i = 0; i < lines.size(); i++) gui.drawString(mc.font, lines.get(i), 11, 11 + 11 * i, 0x8BF5D4);
        }
    }

    private void draw(GuiGraphics gui, Minecraft mc) {
        int color = guide.kind().color;
        var title = Component.translatable("multiblock.mekanismarmory.name." + guide.kind().id);
        var count = report.total() == 0 ? "" : report.placed() + "/" + report.total();
        int textWidth = Math.max(mc.font.width(title) + mc.font.width(count) + 16, Math.max(mc.font.width(position), mc.font.width(detail)));
        int width = Math.min(gui.guiWidth() - 16, Math.max(156, textWidth + 32));
        var lines = mc.font.split(detail, width - 32);
        int bottom = 28 + 11 * lines.size() + (next == null ? 0 : 11);
        gui.fill(7, 7, 7 + width, bottom, 0xBF0A1014);
        gui.fill(7, 7, 9, bottom, 0xFF000000 | color);
        gui.drawString(mc.font, title, 14, 12, color);
        gui.drawString(mc.font, count, width + 1 - mc.font.width(count), 12, 0xCFD9D6);
        gui.fill(14, 22, width + 1, 23, 0xFF465457);
        if (report.total() > 0) gui.fill(14, 22, 14 + (width - 13) * report.placed() / report.total(), 23, 0xFF000000 | color);
        gui.renderItem(icon, 13, next == null ? 23 : 29);
        int y = 27;
        for (var line : lines) {
            gui.drawString(mc.font, line, 33, y, next == null ? (report.complete() ? 0x88FF98 : 0xFFB261)
                  : next.problem() == Problem.MISSING ? 0xFFFFFF : 0xFFAF86);
            y += 11;
        }
        if (next != null) {
            gui.drawString(mc.font, position, 33, y, 0xC2C9CE);
            if (obscured && marker.w > 0 && Math.abs(marker.z) < marker.w) {
                int x = Math.round((marker.x / marker.w + 1) * gui.guiWidth() / 2);
                int cy = Math.round((1 - marker.y / marker.w) * gui.guiHeight() / 2);
                if (x > 6 && x < gui.guiWidth() - 6 && cy > 6 && cy < gui.guiHeight() - 6
                      && (x > width + 13 || cy > bottom + 6)) {
                    gui.renderOutline(x - 5, cy - 5, 11, 11, 0xAA080C10);
                    gui.renderOutline(x - 4, cy - 4, 9, 9, 0xEA000000 | highlight());
                    gui.fill(x - 1, cy - 1, x + 2, cy + 2, 0xEE000000 | highlight());
                }
            }
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        if (codex != null && visible(Minecraft.getInstance())) codex.render(event, Minecraft.getInstance());
        if (active == null
              || active.report == null || active.next == null || !visible(Minecraft.getInstance())) return;
        var camera = event.getCamera().getPosition();
        if (active.obscured) {
            var target = active.next.pos().getCenter().subtract(camera);
            active.marker.set((float) target.x, (float) target.y, (float) target.z, 1)
                  .mul(event.getModelViewMatrix()).mul(event.getProjectionMatrix());
        }
        active.project(event.getPoseStack(), camera);
    }

    private int highlight() {
        return switch (next.problem()) {
            case MISSING -> guide.kind().color;
            case TURN -> 0xFFBD55;
            default -> 0xFF7258;
        };
    }

    private void project(PoseStack pose, Vec3 camera) {
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        var lines = buffers.getBuffer(RenderType.lines());
        var lo = guide.min();
        var hi = guide.max();
        int tint = guide.kind().color;
        LevelRenderer.renderLineBox(pose, lines, lo.getX() - camera.x, lo.getY() - camera.y, lo.getZ() - camera.z,
              hi.getX() + 1 - camera.x, hi.getY() + 1 - camera.y, hi.getZ() + 1 - camera.z,
              red(tint), green(tint), blue(tint), .38F);
        int color = highlight();
        for (Issue issue : obstacles) {
            var p = issue.pos();
            double x = p.getX() - camera.x, y = p.getY() - camera.y, z = p.getZ() - camera.z;
            int rgb = issue.problem() == Problem.TURN ? 0xFFBD55 : 0xFF7258;
            LevelRenderer.renderLineBox(pose, lines, x - .008, y - .008, z - .008, x + 1.008, y + 1.008, z + 1.008,
                  red(rgb), green(rgb), blue(rgb), .82F);
        }
        for (Issue issue : layer) {
            var p = issue.pos();
            boolean focus = issue == next;
            double pad = issue.problem() == Problem.MISSING ? .035 : -.008;
            double x = p.getX() - camera.x, y = p.getY() - camera.y, z = p.getZ() - camera.z;
            int rgb = focus && issue.problem() == Problem.MISSING ? 0xDCFFEF : color;
            LevelRenderer.renderLineBox(pose, lines, x + pad, y + pad, z + pad, x + 1 - pad, y + 1 - pad, z + 1 - pad,
                  red(rgb), green(rgb), blue(rgb), focus ? 1 : .56F);
        }
        buffers.endBatch(RenderType.lines());
        var fill = buffers.getBuffer(RenderType.debugFilledBox());
        var p = next.pos();
        double x = p.getX() - camera.x, y = p.getY() - camera.y, z = p.getZ() - camera.z;
        double pad = next.problem() == Problem.MISSING ? .04 : -.006;
        LevelRenderer.addChainedFilledBoxVertices(pose, fill, x + pad, y + pad, z + pad, x + 1 - pad, y + 1 - pad,
              z + 1 - pad, red(color), green(color), blue(color), .21F);
        if (next.facing() != null) {
            var face = next.facing();
            double dx = face.getStepX(), dy = face.getStepY(), dz = face.getStepZ();
            // A narrowing shaft points at the face which should aim towards the core.
            for (int i = 0; i < 4; i++) {
                double r = i == 0 ? .055 : .205 - i * .05;
                double d = .6 + i * .095;
                marker(pose, fill, x + .5 + d * dx, y + .5 + d * dy, z + .5 + d * dz, r);
            }
        }
        buffers.endBatch(RenderType.debugFilledBox());
    }

    private static void marker(PoseStack pose, VertexConsumer buffer, double x, double y, double z, double r) {
        LevelRenderer.addChainedFilledBoxVertices(pose, buffer, x - r, y - r, z - r, x + r, y + r, z + r, 1, .93F, .65F, .88F);
    }

    private static float red(int rgb) { return (rgb >> 16 & 255) / 255F; }
    private static float green(int rgb) { return (rgb >> 8 & 255) / 255F; }
    private static float blue(int rgb) { return (rgb & 255) / 255F; }
}
