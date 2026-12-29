package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipeConfig;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipeConfig.Rule;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelinePackets;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.ChemicalStack;
import mekanism.client.SpecialColors;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.client.gui.element.slot.SlotType;
import mekanism.common.capabilities.Capabilities;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;

/** Non-container screen. Only explicit Apply requests change the machine; samples are ghost stacks. */
public final class GuiPipeline extends Screen {
    private enum Page { PICK, VERIFY, MANUAL, PORTS, RULES, EDIT, TARGETS, ADVANCED, SAMPLE, STORAGE, STATUS, WIRELESS, DIRECTORY }

    private static final int WIDTH = 246, HEIGHT = 224;
    private static final int SELECTED = 0xFF75F5B5;
    private static final Direction[] SIDES = Direction.values();
    private static final int[] MODE_COLORS = {0, 0xFFFF7878, 0xFFFCAD63, 0xFF80B8FF, 0xFF81E4D1, 0xFF424242};
    private final BlockPos pos;
    private final String kind;
    private final boolean heat, energy, items;
    private final String unit;
    private CompoundTag snapshot;
    private PipeConfig config;
    private Direction side;
    private final PipeFacePreview preview = new PipeFacePreview();
    private final ItemStack[] adjacent = new ItemStack[6];
    private Direction hovering;
    private long hoverSince;
    private Component liveStatus;
    private Component liveRate;

    private int left, top, timer, selected, targetPage;
    private Page page = Page.PORTS;
    private Component message, recent;
    private final GuiPipelineButton[] faceButtons = new GuiPipelineButton[SIDES.length];
    private String trial = "";
    private boolean dirty;
    private ItemStack sample = ItemStack.EMPTY;
    private ItemStack blockIcon = ItemStack.EMPTY;
    private long revision;

    public GuiPipeline(BlockPos pos, Direction side, CompoundTag snapshot) {
        super(tr("title"));
        this.pos = pos;
        this.side = side;
        this.snapshot = snapshot;
        PipeMarker.session(snapshot.getLong("token"));
        kind = snapshot.getString("kind");
        heat = kind.equals("thermodynamic_conductor");
        energy = kind.equals("universal_cable");
        items = kind.equals("logistical_transporter");
        unit = heat ? "K" : energy ? "J" : items ? "" : "mB";
        config = PipeConfig.read(snapshot.getCompound("config"));
        recent = lastTransfer();
        if(snapshot.getBoolean("radioPanel")) {
            page=Page.WIRELESS;
            selectQuickFace();
        }
        PipelineVisuals.select(pos, config);
    }

    private final ChannelBrowser browser=new ChannelBrowser();

    public void updateDirectory(CompoundTag data) {
        if (page==Page.DIRECTORY && data.getLong("token")==snapshot.getLong("token") && browser.receive(data)) {
            boolean focused=getFocused() instanceof EditBox;
            rebuildWidgets();
            if (focused && browser.search!=null) setFocused(browser.search);
        }
    }

    public PipeConfig config() { return config; }
    public BlockPos pos() { return pos; }
    @Override public boolean isPauseScreen() { return false; }

    public void update(CompoundTag next) {
        if(next.getLong("token")!=snapshot.getLong("token"))return;
        if(!next.contains("config")) {
            if(next.getInt("revision")!=snapshot.getInt("revision"))return;
            next.put("config",snapshot.getCompound("config"));
        }
        String result = next.getString("result");
        var preview = next.getCompound("preview");
        if (!result.isEmpty()) message = Component.translatable(result);
        if (!preview.isEmpty()) {
            trial = previewText(preview);
            message = null;
        }
        boolean applied = result.equals("pipe.mekanismarmory.applied");
        boolean changed = !snapshot.getCompound("config").equals(next.getCompound("config"));
        boolean hadTransfer = recent != null;
        if(!next.contains("peers")) {
            next.putInt("peers",snapshot.getInt("peers"));
            next.put("targets",snapshot.getList("targets",Tag.TAG_COMPOUND));
        }
        boolean facesChanged=!next.get("neighbors").equals(snapshot.get("neighbors"));
        if(page==Page.WIRELESS && !facesChanged) {
            for(Direction d:SIDES)if(usable(d)!=usable(next,d)) {facesChanged=true;break;}
        }
        snapshot = next;
        if (page==Page.WIRELESS) refreshRadioStatus();
        if (facesChanged && page == Page.PORTS) cacheNeighbors();
        if(page==Page.WIRELESS && facesChanged) {
            cacheNeighbors();
            rebuildWidgets();
        }
        recent = lastTransfer();


        if (page == Page.STATUS && hadTransfer != (recent != null)) rebuildWidgets();
        if (reloadTargets) {
            reloadTargets = false;
            if (page == Page.TARGETS) rebuildWidgets();
        }
        if (applied) {
            if(page==Page.WIRELESS || page==Page.VERIFY)message=null;
            baseRevision = next.getInt("revision");
            if (submitted != revision) message = null;
        }
        if (applied || changed) {
            var actual = PipeConfig.read(next.getCompound("config"));
            PipelineVisuals.select(pos, actual);
            // Never let a delayed acknowledgement replace edits made after clicking Apply.
            if (!dirty || (applied && submitted == revision)) {
                dirty = false;
                config = actual;
                if(page==Page.VERIFY)page=Page.WIRELESS;
                if(page==Page.WIRELESS) {
                    selectQuickFace();
                    picker.search("");
                }
                selected = Math.min(selected, Math.max(0, config.rules.size() - 1));
                if (config.rules.isEmpty() && rulePage()) page = Page.RULES;
                rebuildWidgets();
            }
        }
    }

    private long submitted = -1;
    private int baseRevision;

    @Override public void tick() {
        if (minecraft.player == null || minecraft.level == null || !minecraft.player.isAlive()
              || !minecraft.player.canInteractWithBlock(pos, 1) || minecraft.level.isEmptyBlock(pos)) {
            onClose();
        } else if (page==Page.DIRECTORY) {
            browser.tick(pos,snapshot.getLong("token"));
        } else if(page==Page.WIRELESS || page==Page.PICK || page==Page.VERIFY) {
            if(page!=Page.VERIFY)picker.tick(q->{
                q.putBoolean("sending",quickMode!=3);
                PipelinePackets.picker(pos,snapshot.getLong("token"),q);
            });
            if(page!=Page.PICK && ++timer%20==0)PipelinePackets.request(pos,"quick",snapshot,config);
        } else if (++timer % 20 == 0) {
            PipelinePackets.request(pos, "refresh", snapshot, config);
        }
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.mekanismarmory.pipe." + key, args);
    }

    private void changed() {
        if (!dirty) baseRevision = snapshot.getInt("revision");
        dirty = true;
        revision++;
        message = null;
        trial = "";
    }

    private void send(String action) {
        if (!action.equals("refresh") && !action.equals("return") && config.wireless && config.frequency.isBlank()) {
            message=tr("frequency_needed");
            return;
        }
        try {
            var edited = config.write();
            PipeConfig.read(edited);
            if (edited.sizeInBytes() > 99_000 || config.rules.stream().anyMatch(r -> r.exact.sizeInBytes() > 8_192))
                throw new IllegalArgumentException("configuration size");
        } catch (IllegalArgumentException invalid) {
            message = tr("invalid");
            return;
        }
        if (action.equals("apply")) {
            if (dirty && snapshot.getInt("revision") != baseRevision) {
                message = Component.translatable("pipe.mekanismarmory.stale");
                return;
            }
            submitted = revision;
        }
        PipelinePackets.request(pos, action, snapshot, config);
        if (action.equals("preview")) go(Page.STATUS);
    }

    private boolean rulePage() {
        return page == Page.EDIT || page == Page.ADVANCED || page == Page.TARGETS || page == Page.SAMPLE;
    }

    private void go(Page next) {
        if((next==Page.PORTS || next==Page.MANUAL || next==Page.RULES || next==Page.TARGETS)
              && snapshot.getInt("wirelessTier")>0)PipelinePackets.request(pos,"refresh",snapshot,config);
        if(next==Page.TARGETS)reloadTargets=true;
        if(next==Page.WIRELESS && page!=Page.WIRELESS) {
            if(page==Page.PORTS || page==Page.MANUAL)selectQuickFace();
            picker.search("");
        }
        page = next;
        rebuildWidgets();
    }

    private void edit(Runnable change) {
        change.run();
        changed();
        rebuildWidgets();
    }

    private GuiPipelineButton button(int x, int y, int w, int h, Component text, Runnable press) {
        return addRenderableWidget(new GuiPipelineButton(left + x, top + y, w, h, text, press));
    }

    private GuiPipelineButton hint(GuiPipelineButton button, Component tip) {
        button.setTooltip(Tooltip.create(tip));
        button.setTooltipDelay(Duration.ofMillis(420));
        return button;
    }

    private GuiPipelineButton icon(int x, int y, String path, int size, String key, Runnable press) {
        return hint(button(x, y, 18, 18, tr(key), press).icon("button/" + path, size), tr(key));
    }

    private void tab(int row, Page target, String path) {
        boolean current = page == target || target == Page.RULES && rulePage();
        var text = tr(heat && target == Page.STORAGE ? "thermal" : target.name().toLowerCase(Locale.ROOT));
        hint(button(-25, 14 + row * 27, 26, 26, text, () -> go(target)).tab(true).icon(path, 18), text)
              .accent(current ? SELECTED : 0);
    }

    @Override protected void init() {
        blockIcon = minecraft.level.getBlockState(pos).getBlock().asItem().getDefaultInstance();
        hovering = null;
        java.util.Arrays.fill(faceButtons,null);
        left = (width - WIDTH) / 2;
        if (facesPage()) {
            preview.front();
            cacheNeighbors();
            left = Math.min(left, 34);
        }
        top = (height - HEIGHT) / 2;
        if (!snapshot.getBoolean("radioPanel")) {
            tab(0, Page.PORTS, "configuration");
            if (!heat) tab(1, Page.RULES, "sorting");
            tab(heat ? 1 : 2, Page.STORAGE, switch (kind) {
                case "mechanical_pipe" -> "fluids";
                case "pressurized_tube" -> "chemicals";
                case "thermodynamic_conductor" -> "heat";
                case "universal_cable" -> "energy";
                default -> "items";
            });
            tab(heat ? 2 : 3, Page.STATUS, "stats");
        } else {
            hint(button(WIDTH-1,41,26,26,tr("wireless"),() -> go(Page.WIRELESS))
                  .tab(false).icon("frequency",18),tr("wireless")).accent(page==Page.WIRELESS || page==Page.DIRECTORY || config.wireless ? SELECTED : 0);
        }
        if (!snapshot.getBoolean("radioPanel")) hint(button(WIDTH - 1, 14, 26, 26, tr("visuals"), () -> PipelineVisuals.open(this, pos))
              .tab(false).icon("button/skin", 18), tr("visuals"));
        if ((!config.wireless || snapshot.getBoolean("radioPanel")) && page!=Page.DIRECTORY && page!=Page.PICK && page!=Page.VERIFY && page!=Page.WIRELESS) hint(button(161, 6, 56, 16, tr(config.enabled ? "enabled" : "disabled"),
              () -> edit(() -> config.enabled = !config.enabled)), tr("enable_tip")).accent(config.enabled ? SELECTED : 0);
        icon(220, 5, "close", 12, "close", this::onClose);
        switch (page) {
            case PORTS -> ports();
            case RULES -> rules();
            case EDIT -> editor();
            case SAMPLE -> samples();
            case TARGETS -> targets();
            case ADVANCED -> advanced();
            case STORAGE -> storage();
            case STATUS -> status();
            case WIRELESS -> {quick();return;}
            case PICK -> {pick();return;}
            case VERIFY -> {verify();return;}
            case MANUAL -> wireless();
            case DIRECTORY -> {
                browser.widgets(left,top,this::addRenderableWidget,() -> go(Page.WIRELESS),this::rebuildWidgets,name->{
                    if (name.isEmpty()) {
                        config.frequency="";
                        config.wireless=false;
                        changed();
                        go(Page.WIRELESS);
                    } else chooseFrequency(name);
                });
                if (browser.editor!=null) {
                    addRenderableWidget(browser.editor);
                    setInitialFocus(browser.editor);
                }
                if (browser.search!=null) addRenderableWidget(browser.search);
                return;
            }
        }
        if (rulePage()) {
            button(8, 198, 65, 18, tr("back"), () -> go(page == Page.EDIT ? Page.RULES : Page.EDIT));
        } else {
            button(8, 198, 65, 18, tr("reset"), this::reset);
        }
        button(78, 198, 74, 18, tr("preview"), () -> send("preview"));
        button(157, 198, 81, 18, tr("apply"), () -> send("apply")).accent(dirty ? SELECTED : 0);
    }

    private void reset() {
        config = PipeConfig.read(snapshot.getCompound("config"));
        dirty = false;
        trial = "";
        message = null;
        selected = 0;
        selectQuickFace();
        picker.search("");
        rebuildWidgets();
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        if (!facesPage()) super.renderBackground(g, mx, my, delta);
        else g.fill(0,0,width,height,hovering == null ? 0x52000000 : 0x16000000);
        GuiUtils.renderBackgroundTexture(g, GuiMekanism.BASE_BACKGROUND, 4, 4, left, top, WIDTH, HEIGHT, 256, 256);
        g.renderItem(blockIcon, left + 7, top + 5);
        Component title = tr(page.name().toLowerCase(Locale.ROOT));
        if (page==Page.DIRECTORY)title=RadioDrawing.text("channels");
        if (page==Page.PICK)title=quickText("pick_for",tr(kind));
        if (page==Page.VERIFY)title=quickText("confirm");
        if (page==Page.MANUAL)title=tr("wireless");
        if (heat && page == Page.STORAGE) title = tr("thermal");
        line(g, mx, my, 27, 10, page==Page.PICK?189:page==Page.DIRECTORY?61:130, title, false);
        g.fill(left + 8, top + 24, left + WIDTH - 8, top + 25, 0xFF929292);
        g.fill(left + 8, top + 25, left + WIDTH - 8, top + 26, 0xFFEDEDED);
        if (page==Page.DIRECTORY) {
            browser.background(g,font,left,top);
            return;
        }
        if (page==Page.WIRELESS) {
            inner(g,8,52,103,140);
            inner(g,114,52,124,140);
            return;
        }
        if (page==Page.PICK) return;
        inner(g, 8, 165, 230, 29);
        Component status = message != null ? message : dirty ? tr("changed") : state();
        if (recent != null && page != Page.STATUS) status = tr("neighbor", status, recent);
        line(g, mx, my, 13, 170, 220, status, true);
        line(g, mx, my, 13, 181, 220, heat ? tr("temperature", snapshot.getLong("rate"))
              : tr("summary", snapshot.getLong("rate"), unit, snapshot.getInt("pending")), true);
    }

    private Component state() {
        String key = snapshot.getString("status");
        return key.isEmpty() ? tr("idle") : Component.translatable(key);
    }

    private void line(GuiGraphics g, int mx, int my, int x, int y, int w, Component text, boolean screen) {
        boolean cut = font.width(text) > w;
        String s = text.getString();
        if (cut) {
            s = font.plainSubstrByWidth(s, w - font.width("…")) + "…";
            if (mx >= left+x && mx <= left+x+w && my >= top+y && my <= top+y+10) setTooltipForNextRenderPass(text);
        }
        g.drawString(font, s, left + x, top + y, (screen ? SpecialColors.TEXT_SCREEN : SpecialColors.TEXT_TITLE).argb(), false);
    }

    private void label(int x, int y, int w, Component text) {
        addRenderableOnly((g, mx, my, delta) -> line(g, mx, my, x, y, w, text, false));
    }

    private void inner(GuiGraphics g, int x, int y, int w, int h) {
        GuiUtils.renderBackgroundTexture(g, GuiInnerScreen.SCREEN, 32, 32, left+x, top+y, w, h, 256, 256);
    }

    private void display(int x, int y, int w, Supplier<Component> text) {
        addRenderableOnly((g, mx, my, delta) -> {
            inner(g, x, y, w, 18);
            line(g, mx, my, x+5, y+5, w-10, text.get(), true);
        });
    }

    private EditBox field(int x, int y, int w, String key, String value, int length, Consumer<String> save) {
        var input = addRenderableWidget(new EditBox(font, left+x, top+y, w, 16, tr(key)));
        input.setMaxLength(length);
        input.setValue(value);
        input.setResponder(s -> {
            save.accept(s);
            changed();
        });
        input.setTooltip(Tooltip.create(tr(key)));
        input.setTooltipDelay(Duration.ofMillis(680));
        return input;
    }

    private void number(int x, int y, int w, String key, long value, long max, LongConsumer save) {
        var input = field(x, y, w, key, Long.toString(value), 19, s -> save.accept(s.isEmpty() ? 0 : Long.parseLong(s)));
        input.setFilter(s -> {
            if (s.isEmpty()) return true;
            try {
                return s.chars().allMatch(Character::isDigit) && Long.parseLong(s) <= max;
            } catch (NumberFormatException e) {
                return false;
            }
        });
    }

    private static Component side(Direction face) { return tr("side." + face.getName()); }
    private Component neighbor(Direction face) {
        var names = snapshot.getList("neighbors", Tag.TAG_STRING);
        var details = snapshot.getList("faceInfo", Tag.TAG_STRING);
        int i = face.ordinal();
        Component name = names.size() == 6 ? tr("neighbor", side(face), Component.translatable(names.getString(i))) : side(face);
        String info = details.size() == 6 ? details.getString(i) : "";
        if (info.isBlank() || info.equals("available")) return name;
        int separator = info.indexOf(" × ");
        if (separator > 0 && !energy) info = resourceName(info.substring(0,separator)).getString()+info.substring(separator);
        return tr("neighbor", name, info.startsWith("pipe.mekanismarmory.") ? Component.translatable(info) : info);
    }

    private void ports() {
        var port = config.ports[side.ordinal()];
        display(8, 31, 230, () -> neighbor(side));
        faceGrid(55, 21, 25);
        hint(button(8, 137, 87, 20, tr("mode." + port.mode), () -> edit(() ->
              port.mode = heat && port.mode < 4 ? 4 : (port.mode + 1) % 6)), tr("mode_tip." + port.mode))
              .accent(MODE_COLORS[port.mode]);
        if (heat) {
            label(103, 65, 135, tr("thermal"));
            display(103, 80, 135, () -> tr("temperature", snapshot.getLong("rate")));
            button(103, 114, 135, 19, tr("thermal"), () -> go(Page.STORAGE));
            return;
        }
        label(103, 59, 50, tr("name"));
        field(153, 55, 85, "name", port.name, 24, s -> port.name = s);
        label(103, 79, 50, tr("group"));
        field(153, 75, 85, "group", port.group, 24, s -> port.group = s);
        label(103, 99, 50, tr("limit"));
        number(153, 95, 85, "limit_tip", port.limit, Long.MAX_VALUE, v -> port.limit = v);
        label(103, 119, 50, tr("priority"));
        number(153, 115, 85, "priority_tip", port.priority, 9, v -> port.priority = (int) v);
        label(103, 143, 50, tr("signal"));
        button(153, 137, 85, 20, tr("rs." + port.redstone), () -> edit(() -> port.redstone = (port.redstone+1)%4));
    }

    private Component titleOf(Rule r) {
        if (energy) return tr("power");
        if (r.filter.isEmpty()) return tr("any");
        return resourceName(r.filter);
    }

    private String previewText(CompoundTag preview) {
        var result = new StringBuilder();
        if (preview.contains("temperature")) result.append(preview.getLong("temperature")).append(" K · ");
        if (preview.contains("rule")) result.append('#').append(preview.getInt("rule")).append(' ');
        if (preview.contains("resource")) {
            result.append((energy ? tr("power") : resourceName(preview.getString("resource"))).getString()).append(" → ");
        }
        var steps = preview.getList("steps",Tag.TAG_COMPOUND);
        if (steps.isEmpty()) return result.append(Component.translatable("pipe.mekanismarmory."+preview.getString("reason")).getString()).toString();
        for (int i=0;i<steps.size();i++) {
            if (i>0) result.append(", ");
            var entry = steps.getCompound(i);
            var name = entry.getString("name");
            result.append(name.isBlank() ? tr("side."+entry.getString("side")).getString() : name)
                  .append(" × ").append(entry.getLong("amount")).append(unit);
        }
        return result.toString();
    }

    private Component lastTransfer() {
        String resource = snapshot.getString("lastResource"), target = snapshot.getString("lastTarget");
        if (target.isBlank() && snapshot.contains("lastFace")) target = tr("side."+snapshot.getString("lastFace")).getString();
        if (resource.isBlank()) return target.isBlank() ? null : tr("last_target", target);
        Component name = energy ? tr("power") : resourceName(resource);
        return target.isBlank() ? tr("last_resource", name) : tr("last", name, target);
    }

    private Component resourceName(String resource) {
        var id = ResourceLocation.tryParse(resource);
        if (id != null) {
            if (items && BuiltInRegistries.ITEM.containsKey(id)) return BuiltInRegistries.ITEM.get(id).getDescription();
            if (kind.equals("mechanical_pipe") && BuiltInRegistries.FLUID.containsKey(id))
                return BuiltInRegistries.FLUID.get(id).getFluidType().getDescription();
            if (kind.equals("pressurized_tube") && MekanismAPI.CHEMICAL_REGISTRY.containsKey(id))
                return MekanismAPI.CHEMICAL_REGISTRY.get(id).getTextComponent();
        }
        return Component.literal(resource);
    }

    private void rules() {
        int first = selected / 5 * 5;
        if (config.rules.isEmpty()) {
            display(8, 34, 230, () -> tr("no_rules"));
            paragraph(12, 62, 222, 6, () -> tr(config.wireless ? "radio_hint" : "start"));
        }
        for (int i = first; i < Math.min(first + 5, config.rules.size()); i++) {
            var r = config.rules.get(i);
            int index = i, y = 31 + 21 * (i - first);
            var faces=new java.util.StringJoiner("/");
            for(Direction d:SIDES)if((r.faces & (1<<d.ordinal()))!=0)faces.add(side(d).getString());
            Component name=quickText("route",r.faces==63?tr("all_sides"):faces.toString(),titleOf(r),quickText("outputs",r.targets.size()));
            hint(button(8, y, 170, 18, name, () -> { selected = index; sample = ItemStack.EMPTY; go(Page.EDIT); }), name.copy().append(" · ").append(tr("strategy."+r.strategy)));
            icon(180, y, "up", 14, "up", () -> edit(() -> {
                Collections.swap(config.rules, index, index - 1);
                selected = index - 1;
            })).active = i > 0;
            icon(200, y, "down", 14, "down", () -> edit(() -> {
                Collections.swap(config.rules, index, index + 1);
                selected = index + 1;
            })).active = i < config.rules.size() - 1;
            icon(220, y, "close", 12, "delete", () -> edit(() -> {
                config.rules.remove(index);
                selected = Math.max(0, index - 1);
            }));
        }
        pager(first / 5, config.rules.size(), 5, p -> selected = p * 5);
        button(125, 138, 113, 20, tr("new_rule"), () -> {
            config.rules.add(new Rule());
            selected = config.rules.size()-1;
            sample = ItemStack.EMPTY;
            changed();
            go(Page.EDIT);
        }).active = config.rules.size() < 16;
    }

    private void pager(int current, int count, int size, Consumer<Integer> turn) {
        int pages = Math.max(1, Math.ceilDiv(count, size));
        icon(8, 139, "left", 12, "prev", () -> { turn.accept(current-1); rebuildWidgets(); }).active = current > 0;
        display(28, 139, 59, () -> Component.literal((current + 1) + " / " + pages));
        icon(89, 139, "right", 12, "next", () -> { turn.accept(current+1); rebuildWidgets(); }).active = current+1 < pages;
    }

    private void editor() {
        Rule rule = config.rules.get(selected);
        label(9,35,60,quickText("from"));
        button(74,30,164,18,tr("all_sides"),()->edit(()->rule.faces=63)).accent(rule.faces==63?SELECTED:0);
        for(Direction d:SIDES) {
            int bit=1<<d.ordinal();
            hint(button(8+d.ordinal()*39,50,35,18,side(d),()->edit(()->rule.faces^=bit)),neighbor(d))
                  .accent((rule.faces&bit)==0?0:SELECTED);
        }
        label(9,75,60,quickText("what"));
        if(energy)display(74,71,164,()->tr("power"));
        else {
            var input=field(74,71,100,"filter_tip",rule.filter,128,value->{
                rule.filter=value;
                rule.exact=new CompoundTag();
                sample=ItemStack.EMPTY;
            });
            input.setHint(tr("filter_hint"));
            button(176,70,62,18,tr("sample"),()->go(Page.SAMPLE));
        }
        label(9,96,60,quickText("to"));
        button(74,91,164,18,tr("destinations",rule.targets.size()),()->{targetPage=0;go(Page.TARGETS);});
        label(9, 116, 65, tr("strategy"));
        hint(button(74, 111, 164, 18, tr("strategy." + rule.strategy),
              () -> edit(() -> rule.strategy = (rule.strategy + 1) % 7)), tr("strategy_tip." + rule.strategy));
        if (!energy) {
            button(8, 137, 71, 18, tr(rule.blacklist ? "exclude" : "include"), () -> edit(() -> rule.blacklist = !rule.blacklist));
            if (items) {
                var exact = hint(button(81, 137, 77, 18, tr(rule.exact.isEmpty() ? "type" : "exact"), () -> {
                    if (rule.exact.isEmpty()) {
                        if (sample.isEmpty()) {
                            message = tr("pick_exact");
                            go(Page.SAMPLE);
                        } else edit(() -> rule.exact = (CompoundTag) sample.save(minecraft.level.registryAccess()));
                    } else edit(() -> rule.exact = new CompoundTag());
                }), tr("exact_tip"));
                if (!rule.exact.isEmpty()) exact.accent(SELECTED);
            }
        } else label(8, 122, 230, tr("energy_tip"));
        button(160,137,78,18,tr("advanced"),()->go(Page.ADVANCED));
    }

    private record Destination(String id, Component name, Component details) {}

    private List<Destination> destinations(Rule rule) {
        var available = new LinkedHashMap<String, Destination>();
        var names = new LinkedHashMap<String, Destination>();
        for (Tag entry : snapshot.getList("targets", Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) entry;
            var dir = Direction.byName(tag.getString("side"));
            String id = tag.getString("id"), group = tag.getString("group"), name = tag.getString("name");
            Component coords = tr("coords", tag.getInt("x"), tag.getInt("y"), tag.getInt("z"),
                  dir == null ? Component.empty() : side(dir));
            if (tag.contains("dimension")) coords = tr("neighbor",coords,tag.getString("dimension"));
            Component label = name.isBlank() ? coords : Component.literal(name);
            if (tag.contains("dimension")) label = Component.literal("⇄ ").append(label);
            names.put(id, new Destination(id, label, tr("neighbor", label, coords)));
            if (!group.isBlank()) {
                String groupId = "@" + group;
                names.put(groupId, new Destination(groupId, Component.literal(groupId), tr("group_tip", group)));
            }
        }
        for (String id : rule.targets) available.put(id, names.getOrDefault(id,
              new Destination(id, tr("missing"), Component.literal(id))));
        if (!rule.overflow.isEmpty() && !names.containsKey(rule.overflow))
            available.put(rule.overflow, new Destination(rule.overflow, tr("missing"), Component.literal(rule.overflow)));
        available.putAll(names);
        return List.copyOf(available.values());
    }

    private void targets() {
        Rule r = config.rules.get(selected);
        var rows = destinations(r);
        targetPage = Math.min(targetPage, Math.max(0, (rows.size()-1)/4));
        if (rows.isEmpty()) paragraph(11, 43, 220, 7, () -> tr("no_targets"));
        else {
            label(8, 32, 122, tr("choose_target"));
            label(130, 32, 54, tr("weight"));
            label(216, 32, 22, tr("overflow"));
        }
        for (int i=4*targetPage; i<Math.min(rows.size(),4*targetPage+4); i++) {
            int y = 47 + i%4 * 22;
            var dest = rows.get(i);
            int index = r.targets.indexOf(dest.id);
            boolean chosen = index >= 0;
            Component label = chosen ? tr("indexed", index + 1, dest.name) : dest.name;
            hint(button(8, y, 119, 19, label, () -> edit(() -> {
                if (chosen) {
                    r.targets.remove(index);
                    r.weights.remove(index);
                } else if (r.targets.size() < 16) {
                    r.targets.add(dest.id);
                    r.weights.add(1);
                    if (r.overflow.equals(dest.id)) r.overflow = "";
                }
            })), dest.details).accent(chosen ? SELECTED : 0).active = chosen || r.targets.size()<16;
            if (chosen) number(130, y+1, 31, "weight_tip", r.weights.get(index), 100,
                  v -> r.weights.set(index, (int) Math.max(1, v)));
            icon(164, y, "up", 14, "up", () -> edit(() -> {
                Collections.swap(r.targets, index, index-1);
                Collections.swap(r.weights, index, index-1);
            })).active = index > 0;
            icon(184, y, "down", 14, "down", () -> edit(() -> {
                Collections.swap(r.targets, index, index+1);
                Collections.swap(r.weights, index, index+1);
            })).active = chosen && index < r.targets.size()-1;
            icon(220, y, "auto_pull", 14, "overflow_tip", () -> edit(() ->
                  r.overflow = r.overflow.equals(dest.id) ? "" : dest.id))
                  .accent(dest.id.equals(r.overflow) ? SELECTED : 0).active = !chosen;
        }
        pager(targetPage, rows.size(), 4, p -> targetPage=p);
        button(125, 138, 113, 20, tr("rescan"), () -> {send("refresh"); reloadTargets=true;});
    }

    private boolean reloadTargets;

    private void advanced() {
        var rule = config.rules.get(selected);
        display(8, 31, 230, () -> tr("neighbor", titleOf(rule), tr("strategy."+rule.strategy)));
        label(9, 61, 112, tr("keep",unit));
        number(125, 57, 113, "keep_tip", rule.keep, Long.MAX_VALUE, v -> rule.keep = v);
        label(9, 83, 112, tr("min",unit));
        number(125, 79, 113, "min_tip", rule.min, Long.MAX_VALUE, v -> rule.min = v);
        label(9, 105, 112, tr("max",unit));
        number(125, 101, 113, "max_tip", rule.max, Long.MAX_VALUE, v -> rule.max = v);
        paragraph(9, 126, 228, 3, () -> tr("refill_tip"));
    }

    private void storage() {
        if (heat) {
            display(8, 31, 230, () -> tr("temperature", snapshot.getLong("rate")));
            label(9, 61, 112, tr("threshold"));
            number(125, 57, 113, "threshold", config.temp, Integer.MAX_VALUE, v -> config.temp = (int) v);
            button(8, 82, 230, 19, tr(config.hot ? "hot" : "cold"), () -> edit(() -> config.hot = !config.hot));
            paragraph(9, 112, 226, 4, () -> tr("thermal_tip"));
            return;
        }
        display(8, 31, 230, () -> tr("pending", snapshot.getInt("pending"), config.buffer));
        label(9, 60, 112, tr("buffer"));
        number(125, 56, 113, "buffer_tip", config.buffer, 64, v -> config.buffer = (int)v);
        if (energy) {
            label(9, 81, 112, tr("reserve"));
            number(125, 77, 113, "reserve", config.reserve, Long.MAX_VALUE, v -> config.reserve = v);
        }
        display(8, 98, 230, () -> snapshot.getString("info").isBlank() ? tr("empty") : Component.literal(snapshot.getString("info")));
        button(8, 120, 230, 19, tr("return"), () -> send("return"));
        label(9, 146, 228, tr("buffer_note"));
    }

    private void paragraph(int x, int y, int width, int rows, Supplier<Component> source) {
        addRenderableOnly((g, mx, my, delta) -> {
            Component value = source.get();
            var lines = font.split(value, width);
            for (int i = 0; i < Math.min(rows, lines.size()); i++) {
                g.drawString(font, lines.get(i), left+x, top+y+i*11, SpecialColors.TEXT_TITLE.argb(), false);
            }
            if (lines.size() > rows && mx >= left+x && mx < left+x+width && my >= top+y && my < top+y+rows*11)
                setTooltipForNextRenderPass(value);
        });
    }

    private final ChannelPicker picker=new ChannelPicker();
    private final GuiPipelineButton[] choices=new GuiPipelineButton[5];
    private GuiPipelineButton use,previous,following,recommend;
    private int quickMode;

    private static Component quickText(String key,Object... args) {
        return ChannelPicker.text(key,args);
    }

    public void channels(CompoundTag tag) {
        if((page!=Page.PICK && page!=Page.WIRELESS) || tag.getLong("token")!=snapshot.getLong("token")
              || !picker.receive(tag))return;
        if(page==Page.PICK)updateChoices();
        else updateRecommendation();
    }

    private boolean usable(Direction d) {return usable(snapshot,d);}

    private boolean usable(CompoundTag infoTag,Direction d) {
        String info=infoTag.getList("faceInfo",Tag.TAG_STRING).getString(d.ordinal());
        return !info.isEmpty() && !info.endsWith(".no_access") && !info.endsWith(".trunk");
    }

    private boolean facesPage() {
        return page==Page.PORTS || page==Page.WIRELESS;
    }

    private void cacheNeighbors() {
        for (var d : SIDES) {
            var target = pos.relative(d);
            adjacent[d.ordinal()] = minecraft.level.hasChunkAt(target)
                  ? minecraft.level.getBlockState(target).getBlock().asItem().getDefaultInstance() : ItemStack.EMPTY;
        }
    }

    void capture(net.neoforged.neoforge.client.event.RenderLevelStageEvent event) {
        if (facesPage() && hovering != null) preview.capture(event,pos);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float delta) {
        Direction hover = null;
        if (facesPage()) for (Direction d : SIDES) {
            var b = faceButtons[d.ordinal()];
            if (b != null && b.isMouseOver(mx,my)) { hover=d; break; }
        }
        long now = net.minecraft.Util.getMillis();
        if (hover != hovering) { hovering=hover; hoverSince=now; }
        if (hover != null && now-hoverSince >= 300) {
            // Keep the controls stationary and expose the world, even at GUI scale 4.
            g.fill(0,0,width,height,0x18000000);
            preview.draw(g,pos,hover,config.ports[hover.ordinal()].mode);
            if (page == Page.WIRELESS) inner(g,8,52,103,140);
            for (var b : faceButtons) b.render(g,mx,my,delta);
            inner(g,8,30,230,18);
            line(g,mx,my,13,35,220,neighbor(hover),true);
        } else {
            if (hover!=null) preview.draw(g,pos,hover,config.ports[hover.ordinal()].mode);
            super.render(g,mx,my,delta);
        }
    }

    private void faceGrid(int y, int w, int h) {
        for (int i=0;i<6;i++) {
            Direction d = preview.relative(i);
            int col = i==0 || i==5 ? 1 : i-1;
            int row = i==0 ? 0 : i==5 ? 2 : 1;
            Component relative = RadioDrawing.text("face"+i);
            Component caption = i==0 || i==5 ? relative : relative.copy().append("·").append(side(d));
            int x0=left+8+col*w, y0=top+y+row*h;
            var b=new GuiPipelineButton(x0,y0,w-1,h-1,caption,()->{
                if (side == d) return;
                side=d;
                selectQuickFace();
                picker.search("");
                rebuildWidgets();
            }) {
                @Override public void renderWidget(GuiGraphics g,int mx,int my,float delta) {
                    super.renderWidget(g,mx,my,delta);
                    int mode=config.ports[d.ordinal()].mode;
                    if (side==d) g.renderOutline(x0,y0,w-1,h-1,SELECTED);
                    var item=adjacent[d.ordinal()];
                    if(!item.isEmpty()) g.renderItem(item,x0+(w-16)/2,y0+1);
                    else g.renderOutline(x0+(w-9)/2,y0+4,8,8,0xFF999999);
                    if(mode>0 && mode<4) RadioDrawing.arrow(g,x0+3,y0+8,8,mode==3,mode==3?RadioDrawing.OUT:RadioDrawing.IN,-1);
                    var txt=GuiPipeline.this.font;
                    float scale=Math.min(1F, Math.min((w-3F)/Math.max(1,txt.width(caption)),(h-17F)/10F));
                    g.pose().pushPose();
                    g.pose().translate(x0+(w-1)/2F,y0+16,170);
                    g.pose().scale(scale,scale,1);
                    g.drawString(txt,caption,-txt.width(caption)/2,0,side==d?SELECTED:0xFFFFFFFF,false);
                    g.pose().popPose();
                }
            };
            // Draw the relative label once under the item instead of the default scrolling text.
            b.setMessage(Component.empty());
            faceButtons[d.ordinal()]=addRenderableWidget(b);
        }
    }

    private void selectQuickFace() {
        quickMode=config.ports[side.ordinal()].mode;
    }

    private void mode(int value) {
        if(value==quickMode)return;
        config.ports[side.ordinal()].mode=value;
        quickMode=value;
        picker.search("");
        changed();
        rebuildWidgets();
    }

    private void chooseFrequency(String name) {
        if(name.isBlank())return;
        if (!config.frequency.equals(name) || !config.wireless || !config.enabled) {
            config.frequency=name;
            config.wireless=config.enabled=true;
            changed();
        }
        go(Page.WIRELESS);
    }

    private Component targetName(Direction d) {
        var id=snapshot.getList("neighbors",Tag.TAG_STRING).getString(d.ordinal());
        return tr("neighbor",side(d),Component.translatable(id));
    }

    private Component compact(Component title,int width) {
        if(font.width(title)<=width)return title;
        return Component.literal(font.plainSubstrByWidth(title.getString(),width-font.width("…"))+"…");
    }

    private void refreshRadioStatus() {
        var live=picker.data.getCompound("live");
        liveRate=heat?tr("temperature",snapshot.getLong("rate")):
              Component.literal(ChannelBrowser.speed(kind,snapshot.getLong("rate")));
        liveStatus=picker.data.isEmpty()?null:live.getDouble("rate")>0?RadioDrawing.text("active"):ChannelPicker.live(live,kind);
    }

    private void wirelessFaces() {
        for (int i=0;i<6;i++) {
            Direction d=preview.relative(i);
            var relative=RadioDrawing.text("face"+i);
            var caption=compact(i==0 || i==5 ? relative : relative.copy().append(" · ").append(side(d)),58);
            var item=adjacent[d.ordinal()];
            var row=new GuiPipelineButton(left+11,top+56+i*22,97,22,caption,()->{
                if (side==d) return;
                side=d;
                selectQuickFace();
                picker.search("");
                rebuildWidgets();
            }) {
                @Override public void renderWidget(GuiGraphics g,int mx,int my,float delta) {
                    int x=getX(), y=getY(), mode=config.ports[d.ordinal()].mode;
                    RadioDrawing.row(g,x,y,width,height,side==d,isHoveredOrFocused());
                    if (!item.isEmpty()) g.renderItem(item,x+4,y+3);
                    else g.renderOutline(x+8,y+7,8,8,0xFF818788);
                    g.drawString(GuiPipeline.this.font,caption,x+23,y+7,
                          side==d?SELECTED:item.isEmpty()?RadioDrawing.OFF:0xFFFFFFFF,false);
                    if (!heat && mode>0 && mode<4) RadioDrawing.arrow(g,x+83,y+11,10,mode==3,
                          mode==3?RadioDrawing.OUT:RadioDrawing.IN,-1);
                }
            };
            faceButtons[d.ordinal()]=addRenderableWidget(row);
        }
    }

    private void quick() {
        var channel=config.frequency.isBlank()?quickText("select"):Component.literal(config.frequency);
        hint(button(8,30,142,19,compact(channel,132),()->{picker.search("");go(Page.PICK);}),channel)
              .accent(config.wireless && config.enabled ? SELECTED : 0);
        hint(button(152,30,19,19,Component.empty(),()->edit(()->{
            if(config.wireless)config.enabled=!config.enabled;
            else config.enabled=config.wireless=true;
        })),tr(config.enabled && config.wireless?"radio_off":"radio_on")).active=!config.frequency.isBlank();
        addRenderableOnly((g,mx,my,delta)->RadioDrawing.power(g,left+156,top+34,config.enabled && config.wireless));
        icon(174,30,"inventory",14,"directory",()->{
            browser.open(snapshot.getCompound("config"),kind);
            go(Page.DIRECTORY);
        });
        hint(button(196,30,18,18,Component.literal("×"),()->edit(()->{
            config.wireless=false;
            config.frequency="";
        })),quickText("disconnect")).active=!config.frequency.isBlank();
        hint(button(218,30,19,19,Component.empty(),()->go(Page.MANUAL)).icon("configuration",15),quickText("advanced"));
        wirelessFaces();
        var target = targetName(side);
        addRenderableOnly((g,mx,my,delta)->line(g,mx,my,120,59,112,target,true));
        if (!heat) {
            int i=0;
            for (int m:new int[]{1,2,3,5}) {
                int x=119+i%2*58, y=72+i/2*20;
                var b=hint(button(x,y,56,18,RadioDrawing.text("mode"+m),()->mode(m))
                      .accent(quickMode==m?SELECTED:0),tr("mode_tip."+m));
                b.active=usable(side)||m==5;
                i++;
            }
        } else {
            button(119,74,114,18,tr("thermal"),()->go(Page.STORAGE));
            addRenderableOnly((g,mx,my,delta)->line(g,mx,my,120,98,112,
                  tr(snapshot.getInt("wirelessTier")==2?"scope_all":"scope_local"),true));
        }
        recommend=button(119,168,114,18,tr("query"),()->{
            var row=picker.suggestion();
            if(config.wireless && !dirty) {
                browser.open(snapshot.getCompound("config"),kind);
                go(Page.DIRECTORY);
            } else if(!config.wireless && row!=null)chooseFrequency(row.getString("name"));
            else {picker.search("");go(Page.PICK);}
        });
        updateRecommendation();
        addRenderableOnly((g,mx,my,delta)->{
            boolean enabled=config.wireless && config.enabled;
            boolean flow=enabled && !dirty && picker.data.getCompound("live").getDouble("rate")>0;
            boolean input=quickMode==1 || quickMode==2;
            RadioDrawing.icon(g,"frequency",left+122,top+116,16);
            g.renderItem(blockIcon,left+214,top+116);
            long tick=flow?minecraft.level.getGameTime():-1;
            if (heat || quickMode==3)RadioDrawing.arrow(g,left+142,top+(heat?121:124),68,true,enabled?RadioDrawing.ON:RadioDrawing.OFF,tick);
            if (heat || input)RadioDrawing.arrow(g,left+142,top+(heat?127:124),68,false,enabled?RadioDrawing.IN:RadioDrawing.OFF,tick);
            if (!heat && !input && quickMode!=3)g.fill(left+171,top+124,left+181,top+125,RadioDrawing.OFF);
            var state=message!=null?message:dirty?tr("changed"):!config.wireless?quickText("none"):
                  !config.enabled?tr("disabled"):liveStatus==null?tr("query"):liveStatus;
            line(g,mx,my,120,138,112,state,true);
            line(g,mx,my,120,152,112,liveRate,true);
        });

        button(82,198,72,18,tr("reset"),this::reset);
        button(156,198,82,18,tr("apply"),this::applyQuick).accent(dirty?SELECTED:0).active=dirty;
    }

    private void updateRecommendation() {
        var row=picker.suggestion();
        var title=!config.wireless && row!=null?quickText("join",row.getString("name"),ChannelPicker.peer(row))
              :config.wireless?quickText("flow",Component.literal(config.frequency),targetName(side)):quickText("channels");
        if(config.wireless && (quickMode==1 || quickMode==2))title=quickText("flow",targetName(side),Component.literal(config.frequency));
        if(config.wireless && (heat || quickMode<1 || quickMode>3))title=heat?tr("thermal"):neighbor(side);
        recommend.setMessage(compact(config.wireless?dirty?quickText("channels"):tr("directory"):title,106));
        hint(recommend,title);
        refreshRadioStatus();
    }

    private void applyQuick() {
        var saved=snapshot.getCompound("config");
        boolean switchChannel=config.wireless!=saved.getBoolean("wireless") ||
              config.wireless && !config.frequency.equals(saved.getString("frequency"));
        if(switchChannel && config.wireless && !heat && config.enabled && java.util.Arrays.stream(SIDES).noneMatch(d->{
            int mode=config.ports[d.ordinal()].mode;
            return mode>0 && mode<4 && usable(d);
        })) {
            message=quickText("select_face");
            return;
        }
        if(switchChannel && snapshot.getInt("pending")>0) {
            message=quickText("pending");
            return;
        }
        if(switchChannel && !config.rules.isEmpty()) {
            message=quickText("review_rules");
            return;
        }
        if((switchChannel && saved.getBoolean("wireless")) || !config.rules.isEmpty())go(Page.VERIFY);
        else send("apply");
    }

    private void verify() {
        var old=PipeConfig.read(snapshot.getCompound("config"));
        display(8,32,230,()->quickText("flow",old.wireless?old.frequency:quickText("none"),
              config.wireless?config.frequency:quickText("disconnect")));
        var affected=new java.util.StringJoiner(", ");
        int y=70;
        for (Direction d:SIDES) {
            int mode=config.ports[d.ordinal()].mode;
            int prior=old.ports[d.ordinal()].mode;
            if (mode>0 && mode<4 || prior>0 && prior<4)affected.add(side(d).getString());
            if (mode!=prior) {
                var delta=side(d).copy().append("   ").append(quickText("flow",tr("mode."+prior),tr("mode."+mode)));
                label(12,y,222,delta);
                y+=14;
            }
        }
        if(affected.length()>0)display(8,52,230,()->RadioDrawing.text("faces",affected.toString()));
        button(8,198,110,18,quickText("cancel"),()->go(Page.WIRELESS));
        button(122,198,116,18,quickText("confirm"),()->send("apply"));
    }

    private void pick() {
        var query=addRenderableWidget(new EditBox(font,left+8,top+31,153,17,quickText("search")));
        query.setHint(quickText("search"));
        query.setMaxLength(24);
        query.setValue(picker.prefix);
        query.setResponder(v->{picker.search(v);updateChoices();});
        use=button(164,30,74,19,quickText("create"),()->chooseFrequency(picker.prefix));
        for(int i=0;i<5;i++) {
            int index=i;
            choices[i]=button(8,53+i*22,230,20,Component.empty(),()->chooseFrequency(picker.row(index).getString("name")));
        }
        display(8,166,230,()->picker.data.isEmpty()?tr("query"):picker.rows().isEmpty()?quickText("no_match"):
              tr(snapshot.getInt("wirelessTier")==2?"scope_all":"scope_local"));
        previous=hint(button(8,198,48,18,tr("prev"),()->{picker.turn(-1);updateChoices();}).icon("button/left",12),tr("prev"));
        display(58,198,58,picker::pagination);
        following=hint(button(118,198,48,18,tr("next"),()->{picker.turn(1);updateChoices();}).icon("button/right",12),tr("next"));
        button(169,198,69,18,tr("back"),()->go(Page.WIRELESS));
        updateChoices();
    }

    private void updateChoices() {
        previous.active=picker.page>0;
        following.active=picker.page+1<picker.data.getInt("pages");
        use.active=!picker.prefix.isEmpty() && !picker.data.isEmpty();
        use.setMessage(quickText(use.active && picker.prefix.equals(picker.row(0).getString("name"))?"use":"create"));
        for(int i=0;i<5;i++) {
            var b=choices[i];
            b.visible=b.active=i<picker.rows().size();
            if(!b.visible)continue;
            var row=picker.row(i);
            var full=ChannelPicker.title(row).copy().append("  ·  ").append(ChannelPicker.peer(row));
            b.setMessage(compact(full,220));
            b.accent(row.getString("state").equals("ready")?SELECTED:0);
            hint(b,full);
        }
    }

    private void wireless() {
        display(8,31,230,() -> tr(snapshot.getInt("wirelessTier")==2 ? "scope_all" : "scope_local"));
        label(9,60,88,tr("frequency"));
        field(99,56,139,"frequency",config.frequency,24,value -> config.frequency=value);
        button(8,80,110,19,tr(config.wireless?"radio_on":"radio_off"),() -> edit(() -> {
            config.wireless=!config.wireless;
            if (config.wireless) config.enabled=true;
        })).accent(config.wireless ? SELECTED : 0);
        display(123,80,115,() -> {
            var applied=snapshot.getCompound("config");
            if (!config.wireless || !config.enabled) return tr("radio_idle");
            if (!applied.getBoolean("wireless") || !applied.getBoolean("enabled")
                  || !applied.getString("frequency").equals(config.frequency)) return tr("radio_draft");
            return tr("radio_peers",snapshot.getInt("peers"));
        });
        paragraph(10,104,225,4,() -> tr(heat?"radio_heat":"radio_hint"));
        button(8,146,230,17,tr("directory"),() -> {
            browser.open(snapshot.getCompound("config"),kind);
            go(Page.DIRECTORY);
        });
    }

    private void status() {
        display(8, 31, 230, this::state);
        display(8, 52, 230, () -> tr("diagnostics", snapshot.getList("targets",Tag.TAG_COMPOUND).size(),config.rules.size()));
        if (recent != null) display(8, 73, 230, () -> recent);
        int offset = recent == null ? 0 : 21;
        label(9, 79 + offset, 226, tr("preview"));
        paragraph(9, 94 + offset, 226, recent == null ? 6 : 4, () -> trial.isEmpty() ? tr("try") : Component.literal(trial));
    }

    private ItemStack dragging = ItemStack.EMPTY;

    private int inventorySlot(double mx, double my) {
        int x = (int) Math.floor(mx-left-42), y = (int) Math.floor(my-top-57);
        if (x < 0 || x >= 162 || y < 0 || y >= 76 || y >= 54 && y < 58) return -1;
        return x/18 + (y >= 58 ? 0 : 9 + y/18*9);
    }

    private void samples() {
        dragging = ItemStack.EMPTY;
        var rule = config.rules.get(selected);
        display(65, 31, 139, () -> titleOf(rule));
        addRenderableOnly((g, mx, my, pt) -> {
            ItemStack ghost = sample;
            if (ghost.isEmpty() && items && !rule.filter.isBlank()) {
                ResourceLocation id = ResourceLocation.tryParse(rule.filter);
                if (id != null && BuiltInRegistries.ITEM.containsKey(id)) ghost = BuiltInRegistries.ITEM.get(id).getDefaultInstance();
            }
            slot(g, SlotType.INPUT, 42, 31, ghost);
            var inventory = minecraft.player.getInventory();
            for (int i = 0; i < 36; i++)
                slot(g, SlotType.NORMAL, 42 + i%9*18, i<9 ? 115 : 57+(i/9-1)*18, inventory.getItem(i));
            int hover = inventorySlot(mx,my);
            if (!dragging.isEmpty()) {
                g.renderItem(dragging, mx-8, my-8);
            } else if (hover >= 0) {
                var stack = inventory.getItem(hover);
                if (!stack.isEmpty()) setTooltipForNextRenderPass(stack.getHoverName());
            }
        });
        label(8, 144, 230, tr(items ? "pick_item" : "pick_tank"));
    }

    private void slot(GuiGraphics g, SlotType type, int x, int y, ItemStack stack) {
        g.blit(type.getTexture(), left+x, top+y, 0, 0, 18, 18, 18, 18);
        if (!stack.isEmpty()) g.renderItem(stack, left+x+1, top+y+1);
    }

    @Override public boolean keyPressed(int key,int scan,int modifiers) {
        if (page==Page.DIRECTORY && browser.editor!=null && (key==org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER ||
              key==org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER || key==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE)) {
            browser.finishLabel(key!=org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE,this::rebuildWidgets);
            return true;
        }
        if(page==Page.PICK && (key==org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key==org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)
              && getFocused() instanceof EditBox && use.active) {
            chooseFrequency(picker.prefix);
            return true;
        }
        if(key==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE && (page==Page.VERIFY || page==Page.PICK || page==Page.DIRECTORY)) {
            go(Page.WIRELESS);
            return true;
        }
        return super.keyPressed(key,scan,modifiers);
    }

    @Override public boolean mouseScrolled(double mx,double my,double dx,double dy) {
        if(page==Page.PICK && dy!=0) {
            picker.turn(dy>0?-1:1);
            updateChoices();
            return true;
        }
        if (page==Page.DIRECTORY && dy!=0) {
            browser.scroll(mx<left+113,dy>0?-1:1);
            return true;
        }
        return super.mouseScrolled(mx,my,dx,dy);
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (page == Page.SAMPLE && button == 0) {
            int index = inventorySlot(mx,my);
            if (index >= 0) {
                dragging = minecraft.player.getInventory().getItem(index).copyWithCount(1);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (page == Page.SAMPLE && button == 0 && !dragging.isEmpty()) {
            var stack = dragging;
            dragging = ItemStack.EMPTY;
            if (inventorySlot(mx,my) >= 0 || mx>=left+42 && mx<left+204 && my>=top+31 && my<top+49) {
                selectStack(stack);
            }
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    public Rect2i bounds(int scaledWidth, int scaledHeight) {
        // JEI may cache this area across page changes. Reserve the dock and centered rule editor.
        int center=(scaledWidth-WIDTH)/2, dock=Math.min(center,34);
        return new Rect2i(dock-25,(scaledHeight-HEIGHT)/2,WIDTH+50+center-dock,HEIGHT);
    }

    public Rect2i sampleArea(Object value) {
        if (energy || heat || page != Page.SAMPLE && page != Page.EDIT) return null;
        if (!(value instanceof ItemStack)
              && !(value instanceof ChemicalStack && kind.equals("pressurized_tube"))
              && !(value instanceof FluidStack && kind.equals("mechanical_pipe"))) return null;
        return page == Page.SAMPLE ? new Rect2i(left+42, top+31, 162, 18) : new Rect2i(left+8, top+31, 156, 16);
    }

    public void acceptSample(Object value) {
        if (sampleArea(value) == null) return;
        if (value instanceof ItemStack item && !item.isEmpty()) selectStack(item.copyWithCount(1));
        else if (value instanceof ChemicalStack chemical && !chemical.isEmpty())
            setFilter(MekanismAPI.CHEMICAL_REGISTRY.getKey(chemical.getChemical()), ItemStack.EMPTY);
        else if (value instanceof FluidStack fluid && !fluid.isEmpty())
            setFilter(BuiltInRegistries.FLUID.getKey(fluid.getFluid()), ItemStack.EMPTY);
    }

    private void selectStack(ItemStack stack) {
        ResourceLocation id = null;
        if (items) id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        else if (kind.equals("mechanical_pipe")) {
            var fluid = FluidUtil.getFluidContained(stack);
            if (fluid.isPresent()) id = BuiltInRegistries.FLUID.getKey(fluid.get().getFluid());
        } else {
            var handler = stack.getCapability(Capabilities.CHEMICAL.item());
            if (handler != null) {
                for (int i = 0; i < handler.getChemicalTanks(); i++) {
                    var chemical = handler.getChemicalInTank(i);
                    if (!chemical.isEmpty()) {
                        id = MekanismAPI.CHEMICAL_REGISTRY.getKey(chemical.getChemical());
                        break;
                    }
                }
            }
        }
        setFilter(id, stack);
    }

    private void setFilter(ResourceLocation id, ItemStack stack) {
        if (id == null) {
            message = tr("wrong_sample");
            return;
        }
        sample = stack;
        Rule rule = config.rules.get(selected);
        rule.filter = id.toString();
        rule.exact = new CompoundTag();
        changed();
        go(Page.EDIT);
    }
}
