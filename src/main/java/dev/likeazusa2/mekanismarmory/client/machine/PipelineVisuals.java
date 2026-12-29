package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipeConfig;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import mekanism.client.SpecialColors;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.common.block.states.TransmitterType;
import mekanism.common.config.MekanismConfig;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = MekanismArmory.MOD_ID, dist = Dist.CLIENT)
public final class PipelineVisuals {
    private enum Mode {
        FOLLOW, SHOW, HIDE, NEAR;
        Mode next() { return values()[(ordinal() + 1) % values().length]; }
    }

    private static final EnumMap<TransmitterType, ModConfigSpec.EnumValue<Mode>> TYPES = new EnumMap<>(TransmitterType.class);
    private static final ModConfigSpec.ConfigValue<List<? extends String>> PINS;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> SEGMENTS;
    private static final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Mode> local = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    private static final Map<Long,Integer> undo = new HashMap<>();
    private static int dirty;
    private static final ModConfigSpec.IntValue RADIUS;
    private static final ModConfigSpec.BooleanValue HIGHLIGHT;
    private static final ModConfigSpec SPEC;
    private static final Map<UUID, Mode> NETWORKS = new HashMap<>();
    private static final Map<String, UUID> RESOLVED = new HashMap<>();
    private static final Direction[] SIDES = Direction.values();
    private static final int[] COLORS = {0xD4D9DD, 0xFF7878, 0xFCAD63, 0x80B8FF, 0x81E4D1, 0x858585};
    private static ClientLevel world;
    private static String prefix;
    private static BlockPos selected;
    private static final int[] PORT_MODES = new int[SIDES.length];
    private static int refresh;

    static {
        var builder = new ModConfigSpec.Builder();
        for (Kind kind : Kind.values()) {
            TYPES.put(TransmitterType.valueOf(kind.name()), builder.defineEnum(kind.id, Mode.FOLLOW));
        }
        RADIUS = builder.defineInRange("nearDistance", 16, 4, 64);
        HIGHLIGHT = builder.define("highlightSelectedPorts", false);
        PINS = builder.comment("World, pipe position, kind and visibility. Edit from the pipeline display page.")
              .defineListAllowEmpty("networks", List.<String>of(), () -> "", value -> value instanceof String);
        SEGMENTS = builder.defineListAllowEmpty("segments", List.<String>of(), () -> "", value -> value instanceof String);
        SPEC = builder.build();
    }

    public PipelineVisuals(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, SPEC, "mekanismarmory-pipelines-client.toml");
        NeoForge.EVENT_BUS.addListener(PipelineVisuals::tick);
        NeoForge.EVENT_BUS.addListener(PipelineVisuals::highlight);

    }

    public static boolean visible(TileEntityTransmitter tile, Vec3 camera) {
        if (!SPEC.isLoaded()) return true;
        var entry = TYPES.get(tile.getTransmitterType());
        if (entry == null) return true;
        Mode mode = entry.get();
        if (!NETWORKS.isEmpty()) mode = NETWORKS.getOrDefault(network(tile), mode);
        if (!local.isEmpty()) mode=local.getOrDefault(tile.getBlockPos().asLong(),mode);
        if (mode == Mode.FOLLOW || mode == Mode.SHOW || ArmoryPipelines.tier(tile) == null) return true;
        int radius = RADIUS.getAsInt();
        return mode == Mode.NEAR && tile.getBlockPos().distToCenterSqr(camera) <= radius * radius;
    }

    private static UUID network(TileEntityTransmitter tile) {
        var net = tile.getTransmitter().getTransmitterNetwork();
        return net == null ? null : net.getUUID();
    }

    public static void select(BlockPos pos, PipeConfig settings) {
        syncWorld();
        selected = pos.immutable();
        // Keep the committed port colors independent of the editable GUI draft.
        for (int i = 0; i < PORT_MODES.length; i++) PORT_MODES[i] = settings.enabled ? settings.ports[i].mode : 0;
    }

    public static void open(Screen parent, BlockPos pos) {
        syncWorld();
        if (world != null && world.getBlockEntity(pos) instanceof TileEntityTransmitter tile) {
            refreshNetworks();
            Minecraft.getInstance().setScreen(new DisplayScreen(parent, tile));
        }
    }

    private static void tick(ClientTickEvent.Post event) {
        syncWorld();
        if (dirty>0 && --dirty==0) persist();
        if (world != null && SPEC.isLoaded() && --refresh <= 0) refreshNetworks();
    }

    private static void syncWorld() {
        var mc = Minecraft.getInstance();
        if (mc.level == world) return;
        if(dirty>0)persist();
        local.clear(); undo.clear();
        world = mc.level;
        selected = null;
        refresh = 0;
        NETWORKS.clear();
        RESOLVED.clear();
        if (world != null) {
            var integrated = mc.getSingleplayerServer();
            var remote = mc.getCurrentServer();
            String id = integrated != null ? integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().toString()
                  : remote == null ? "local" : remote.ip;
            prefix = UUID.nameUUIDFromBytes((id + "|" + world.dimension().location()).getBytes(StandardCharsets.UTF_8)) + "/";
            if(SPEC.isLoaded())for(String row:SEGMENTS.get())if(row.startsWith(prefix)){
                try {
                    int split=row.lastIndexOf('/');
                    local.put(Long.parseLong(row.substring(prefix.length(),split)),Mode.valueOf(row.substring(split+1)));
                } catch(IllegalArgumentException | IndexOutOfBoundsException ignored) {}
            }
        }
    }
    private static void persist(){
        dirty=0;
        if(prefix==null || !SPEC.isLoaded())return;
        var list=new ArrayList<String>(SEGMENTS.get());
        list.removeIf(row->row.startsWith(prefix));
        local.forEach((k,v)->list.add(prefix+k+"/"+v.name()));
        SEGMENTS.set(list);
        SPEC.save();
    }
    static int read(long point){
        var mode=local.get(point);
        if(mode==null && world!=null && world.hasChunkAt(BlockPos.of(point)) && world.getBlockEntity(BlockPos.of(point)) instanceof TileEntityTransmitter t){
            var type=TYPES.get(t.getTransmitterType());
            if(type!=null)mode=NETWORKS.getOrDefault(network(t),type.get());
        }
        return mode==null?0:mode.ordinal();
    }
    static void batch(String action,long[] points,int[] values){
        syncWorld();
        if(action.equals("tBegin")){undo.clear();return;}
        for(int i=0;i<points.length;i++){
            long k=points[i];
            int v=values[i];
            if(action.equals("tUndo"))v=undo.getOrDefault(k,0);
            else undo.putIfAbsent(k,local.getOrDefault(k,Mode.FOLLOW).ordinal());
            if(v==0)local.remove(k);
            else local.put(k,Mode.values()[v&3]);
        }
        dirty=10;
    }

    // Resolve anchors once a second. A network UUID can change after an upgrade or split.
    // Never enumerate segments in a render callback or load a chunk to find an anchor.
    private static void refreshNetworks() {
        refresh = 20;
        NETWORKS.clear();
        for (String line : PINS.get()) {
            if (!line.startsWith(prefix)) continue;
            String[] bits = line.substring(prefix.length()).split("/");
            if (bits.length != 3) continue;
            try {
                var pos = BlockPos.of(Long.parseLong(bits[0]));
                var mode = Mode.valueOf(bits[2]);
                if (world.hasChunkAt(pos)) {
                    if (world.getBlockEntity(pos) instanceof TileEntityTransmitter tile
                          && tile.getTransmitterType().name().equals(bits[1]) && ArmoryPipelines.tier(tile) != null) {
                        RESOLVED.put(line, network(tile));
                    } else {
                        RESOLVED.remove(line);
                    }
                }
                UUID id = RESOLVED.get(line);
                if (id != null) NETWORKS.put(id, mode);
            } catch (IllegalArgumentException ignored) {
                // Ignore invalid user-edited rows, retaining unrelated worlds' preferences.
            }
        }
    }

    private static void pin(TileEntityTransmitter tile, Mode mode) {
        UUID id = network(tile);
        String anchor = prefix + tile.getBlockPos().asLong() + "/" + tile.getTransmitterType().name() + "/";
        var rows = new ArrayList<String>(PINS.get());
        rows.removeIf(line -> line.startsWith(anchor) || id != null && id.equals(RESOLVED.get(line)));
        RESOLVED.keySet().retainAll(rows);
        if (mode != Mode.FOLLOW) rows.add(anchor + mode);
        PINS.set(rows);
        refreshNetworks();
    }

    private static int portMode(Direction side) {
        return PORT_MODES[side.ordinal()];
    }

    private static void highlight(RenderLevelStageEvent event) {
        if (Minecraft.getInstance().screen instanceof GuiPipeline gui) {
            if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) gui.capture(event);
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || selected == null || world == null
              || !SPEC.isLoaded() || !HIGHLIGHT.getAsBoolean()) return;
        Minecraft mc = Minecraft.getInstance();
        Vec3 eye = event.getCamera().getPosition();
        if (mc.level != world || mc.player == null || mc.options.hideGui || !mc.player.isHolding(stack -> stack.getItem() instanceof dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineTuner || stack.getItem() instanceof dev.likeazusa2.mekanismarmory.common.transmitter.routing.WirelessLinker)
              || selected.distToCenterSqr(eye) > 24 * 24 || !world.hasChunkAt(selected)
              || !(world.getBlockEntity(selected) instanceof TileEntityTransmitter tile) || ArmoryPipelines.tier(tile) == null) return;
        var source = mc.renderBuffers().bufferSource();
        var lines = source.getBuffer(RenderType.lines());
        var pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(selected.getX() + .5 - eye.x, selected.getY() + .5 - eye.y, selected.getZ() + .5 - eye.z);
        for (var side : SIDES) {
            int color = COLORS[portMode(side)];
            double x = side.getStepX() * .45, y = side.getStepY() * .45, z = side.getStepZ() * .45;
            double dx = x == 0 ? .29 : .025, dy = y == 0 ? .29 : .025, dz = z == 0 ? .29 : .025;
            LevelRenderer.renderLineBox(pose, lines, x - dx, y - dy, z - dz, x + dx, y + dy, z + dz,
                  (color >> 16) / 255F, (color >> 8 & 255) / 255F, (color & 255) / 255F, 1F);
        }
        pose.popPose();
        source.endBatch(RenderType.lines());
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("gui.mekanismarmory.pipeline.display." + key, args);
    }

    private static final class DisplayScreen extends Screen {
        private static final int W = 282, H = 234;
        private final Screen parent;
        private final TileEntityTransmitter tile;
        private final EnumMap<Kind, Mode> drafts = new EnumMap<>(Kind.class);
        private final EnumMap<Kind, ItemStack> icons = new EnumMap<>(Kind.class);
        private int distance = RADIUS.getAsInt();
        private boolean highlight = HIGHLIGHT.getAsBoolean();
        private Mode override;
        private int left, top;

        DisplayScreen(Screen parent, TileEntityTransmitter tile) {
            super(text("title"));
            this.parent = parent;
            this.tile = tile;
            override = NETWORKS.getOrDefault(network(tile), Mode.FOLLOW);
            PipelineTier tier = ArmoryPipelines.tier(tile);
            for (Kind kind : Kind.values()) {
                drafts.put(kind, TYPES.get(TransmitterType.valueOf(kind.name())).get());
                icons.put(kind, new ItemStack(kind.block(tier)));
            }
        }

        private GuiPipelineButton button(int x, int y, int w, Component label, Runnable action) {
            return addRenderableWidget(new GuiPipelineButton(left + x, top + y, w, 17, label, action));
        }

        private Component caption(Mode mode) {
            return text(mode.name().toLowerCase(Locale.ROOT));
        }

        @Override
        protected void init() {
            left = (width - W) / 2;
            top = (height - H) / 2;
            for (Kind kind : Kind.values()) {
                button(168, 36 + 19 * kind.ordinal(), 106, caption(drafts.get(kind)), () -> {
                    drafts.put(kind, drafts.get(kind).next());
                    rebuildWidgets();
                });
            }
            var net = button(168, 131, 106, override == Mode.FOLLOW ? text("inherit") : caption(override), () -> {
                override = override.next();
                rebuildWidgets();
            });
            net.active = network(tile) != null;
            net.setTooltip(Tooltip.create(text(net.active ? "network_hint" : "offline")));
            button(8, 151, 131, text("radius", distance), () -> {
                distance = distance >= 64 ? 8 : Math.min(64, (distance / 8 + 1) * 8);
                rebuildWidgets();
            });
            button(143, 151, 131, text("highlight", highlight ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF), () -> {
                highlight = !highlight;
                rebuildWidgets();
            }).setTooltip(Tooltip.create(text("highlight_hint")));
            button(8, 210, 86, text("reset"), () -> {
                drafts.replaceAll((kind, mode) -> Mode.FOLLOW);
                override = Mode.FOLLOW;
                distance = 16;
                highlight = false;
                rebuildWidgets();
            });
            button(98, 210, 86, CommonComponents.GUI_CANCEL, this::onClose);
            button(188, 210, 86, CommonComponents.GUI_DONE, () -> {
                drafts.forEach((kind, mode) -> TYPES.get(TransmitterType.valueOf(kind.name())).set(mode));
                RADIUS.set(distance);
                HIGHLIGHT.set(highlight);
                if (world == tile.getLevel() && network(tile) != null) pin(tile, override);
                SPEC.save();
                onClose();
            });
        }

        @Override
        public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            super.render(g, mouseX, mouseY, partialTick);
            int ink = SpecialColors.TEXT_TITLE.argb();
            g.drawString(font, title, left + 9, top + 7, ink, false);
            boolean opaque = MekanismConfig.client.opaqueTransmitters.get();
            g.drawString(font, text(opaque ? "opaque" : "local"), left + 11, top + 22,
                  opaque ? 0xFFFFC465 : SpecialColors.TEXT_SCREEN.argb(), false);
            for (Kind kind : Kind.values()) {
                int y = top + 36 + 19 * kind.ordinal();
                g.renderItem(icons.get(kind), left + 8, y);
                g.drawString(font, text(kind.id), left + 29, y + 5, ink, false);
            }
            g.drawString(font, text("network"), left + 10, top + 136, ink, false);
            for (Direction side : SIDES) {
                int x = left + 12 + 88 * (side.ordinal() % 3), y = top + 176 + 14 * (side.ordinal() / 3);
                int mode = portMode(side);
                g.fill(x, y + 1, x + 5, y + 7, 0xFF000000 | COLORS[mode]);
                g.drawString(font, text("face", text(side.getName()), text("port." + mode)),
                      x + 8, y, SpecialColors.TEXT_SCREEN.argb(), false);
            }
        }

        @Override
        public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            super.renderBackground(g, mouseX, mouseY, partialTick);
            GuiUtils.renderBackgroundTexture(g, GuiMekanism.BASE_BACKGROUND, 4, 4, left, top, W, H, 256, 256);
            GuiUtils.renderBackgroundTexture(g, GuiInnerScreen.SCREEN, 32, 32, left + 7, top + 18, W - 14, 16, 256, 256);
            GuiUtils.renderBackgroundTexture(g, GuiInnerScreen.SCREEN, 32, 32, left + 7, top + 171, W - 14, 35, 256, 256);
        }

        @Override public void onClose() { minecraft.setScreen(parent); }
        @Override public boolean isPauseScreen() { return false; }
    }
}
