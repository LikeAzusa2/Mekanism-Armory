package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.FactoryRadio.Port;
import java.util.*;
import mekanism.api.security.IBlockSecurityUtils;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.ChatFormatting;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

public final class WirelessLinker extends Item {
    public enum Role { AUTO, FOLLOW, SEND, RECEIVE, CHANNEL, MANAGE }
    private record Session(InteractionHand hand, ItemStack stack, long token, long expires) {}
    private record Change(GlobalPos pos, int port, int revision, String old, String next, Role role, Kind kind) {}
    private record Pending(Change change, long tick) {}
    private static final Map<Player, Session> editors = new WeakHashMap<>();
    private static final Map<Player, Pending> confirmations = new WeakHashMap<>();

    public WirelessLinker(Properties properties) {
        super(properties.stacksTo(1));
    }

    public static Component text(String key, Object... args) {
        return Component.translatable("gui.mekanismarmory.linker." + key, args);
    }

    private static CompoundTag settings(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getCompound("armory_linker");
    }

    public static String slot(Role role) {
        return switch (role) {
            case SEND -> "tx";
            case RECEIVE -> "rx";
            default -> "quick";
        };
    }

    // Store only validated selection fields, never the session, directory, or arbitrary client NBT.
    private static CompoundTag selection(String name, Kind kind, Port port) {
        var tag = new CompoundTag();
        tag.putString("name", name);
        if (kind != null) tag.putString("kind", kind.id);
        if (port != null) tag.putString("port", port.key);
        return tag;
    }

    private static void save(ItemStack stack, String name, Kind kind, Role role, Port port) {
        save(stack,name,kind,role,port,settings(stack));
    }

    private static void save(ItemStack stack, String name, Kind kind, Role role, Port port, CompoundTag profiles) {
        var tag = selection(name,kind,port);
        tag.putString("role", role.name());
        for (String key : List.of("tx","rx","quick")) {
            if (key.equals(slot(role))) tag.put(key,selection(name,kind,port));
            else if (profiles.contains(key)) tag.put(key,profiles.getCompound(key).copy());
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.put("armory_linker", tag));
    }

    public static Kind kind(CompoundTag data) {
        for (Kind k : Kind.values()) if (k.id.equals(data.getString("kind"))) return k;
        return null;
    }

    public static Port port(CompoundTag data) {
        for (Port p : Port.values()) if (p.key.equals(data.getString("port"))) return p;
        return null;
    }

    public static Role role(CompoundTag data) {
        for (Role r : Role.values()) if (r.name().equals(data.getString("role"))) return r;
        return Role.AUTO;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer server && !player.isSpectator()) {
            confirmations.remove(player);
            var session = new Session(hand, stack, player.getRandom().nextLong(), level.getGameTime() + 6000);
            editors.put(player, session);
            open(server, session, settings(stack), 0);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    private static void open(ServerPlayer player, Session session, CompoundTag draft, int page) {
        draft.putLong("token", session.token);
        draft.put("directory", WirelessDirectory.page(player.serverLevel().getServer(), player.getUUID(), "", "", page));
        PacketDistributor.sendToPlayer(player, new PipelinePackets(BlockPos.ZERO, Direction.UP, "linker", draft));
    }

    static void edit(ServerPlayer player, CompoundTag data) {
        var session = editors.get(player);
        if (session == null || session.token != data.getLong("token") || player.getItemInHand(session.hand) != session.stack
              || !player.isAlive() || player.isSpectator() || player.level().getGameTime() > session.expires) return;
        String name = data.getString("name").strip();
        var port = port(data);
        var kind = kind(data);
        var role = role(data);
        if (!role.name().equals(data.getString("role")) || !valid(data, role)) return;
        var draft = selection(name,kind,port);
        draft.putString("role",role.name());
        for (Role option : List.of(Role.SEND,Role.RECEIVE,Role.AUTO)) {
            String key = slot(option);
            var profile = key.equals(slot(role)) ? data : data.getCompound(key);
            if (!valid(profile,option)) return;
            draft.put(key,selection(profile.getString("name").strip(),kind(profile),port(profile)));
        }
        editors.remove(player);
        if (data.contains("page")) {
            String action = data.getString("action");
            int page = data.getInt("page");
            if (!action.isEmpty()) {
                boolean remove = action.equals("remove");
                if ((!remove && !action.equals("create")) || name.isEmpty() || kind == null) return;
                if (!WirelessDirectory.reserve(player.getServer(),player.getUUID(),kind,name,remove)) {
                    draft.putString("error",remove?"occupied":"limit");
                } else if (remove) {
                    for (String key : List.of("tx","rx","quick")) {
                        var profile = draft.getCompound(key);
                        if (kind(profile)==kind && profile.getString("name").equals(name)) draft.remove(key);
                    }
                    draft.remove("name");
                } else {
                    page = WirelessDirectory.pageOf(player.getServer(),player.getUUID(),kind,name);
                }
            }
            var next = new Session(session.hand, session.stack, player.getRandom().nextLong(), session.expires);
            editors.put(player, next);
            open(player, next, draft, page);
            return;
        }
        if ((role==Role.SEND || role==Role.RECEIVE) && name.isEmpty()) return;
        save(session.stack, name, kind, role, port, draft);
        message(player, "saved", name.isEmpty() ? text("generate") : name);
    }

    private static boolean valid(CompoundTag data, Role role) {
        var name = data.getString("name");
        var kind = kind(data);
        var port = port(data);
        if (name.length()>24 || name.chars().anyMatch(c -> Character.isISOControl(c) || c==167)
              || kind==null && !data.getString("kind").isEmpty()
              || port==null && !data.getString("port").isEmpty()) return false;
        if (port==null) return true;
        return (kind==null || port.kind()==kind) && (role!=Role.SEND || port.sends())
              && (role!=Role.RECEIVE || !port.sends());
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        var data = settings(stack);
        if (!data.getString("name").isBlank()) lines.add(Component.literal(data.getString("name")).withStyle(ChatFormatting.AQUA));
        lines.add(text(role(data).name()));
        lines.add(text("help").copy().withStyle(ChatFormatting.GRAY));
        lines.add(text("read").copy().withStyle(ChatFormatting.GRAY));
    }

    private static InteractionResult message(Player player, String key, Object... args) {
        player.displayClientMessage(text(key, args), true);
        return InteractionResult.CONSUME;
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        return useOn(context);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        var level = ctx.getLevel();
        var pos = ctx.getClickedPos();
        var target = level.getBlockEntity(pos);
        var player = ctx.getPlayer();
        var control = target instanceof TileEntityConfigurableMachine machine ? FactoryControl.get(machine) : null;
        var pipe = target instanceof TileEntityTransmitter t && PipelineRouting.kind(t) != null ? t : null;
        if (player == null || pipe == null && control == null) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        editors.remove(player);
        var previous = confirmations.remove(player);
        var stack = ctx.getItemInHand();
        var owner = player.getUUID();
        if (player.isSpectator() || !player.mayBuild() || !level.mayInteract(player, pos)
              || !player.mayUseItemAt(pos, ctx.getClickedFace(), stack) || !player.canInteractWithBlock(pos, 1)
              || !IBlockSecurityUtils.INSTANCE.canAccess(player, level, pos, target)
              || !(pipe != null ? Wireless.canEdit(pipe, owner) : control.radio.canEdit(owner))) return message(player, "denied");
        if (pipe != null ? Wireless.tier(pipe) < 1 : control.radio.tier() < 1) return message(player, "tier");

        var data = settings(stack);
        boolean read = player.isShiftKeyDown();
        var role = role(data);
        if(!read && role==Role.MANAGE){
            if(pipe!=null && player instanceof ServerPlayer server) PipelinePackets.panel(server,pos,ctx.getClickedFace(),true);
            else return message(player,"port");
            return InteractionResult.SUCCESS;
        }
        boolean send = role == Role.AUTO || role == Role.SEND;
        Kind kind = kind(data);
        Port port = port(data);
        String name = data.getString("name");
        String old;
        boolean source = false;
        PipeConfig config = null;
        Direction face = null;
        int revision = 0;
        boolean modeChanged = false;
        if (pipe != null) {
            Kind actual = PipelineRouting.kind(pipe);
            if (!read && kind != null && kind != actual) return message(player, "wrong");
            kind = actual;
            var state = PipeState.find(pipe);
            if (state != null) revision = state.revision;
            config = state == null ? new PipeConfig() : PipeConfig.read(state.config.write());
            old = config.wireless ? config.frequency : "";
            for (var side : config.ports) source |= side.mode == 1 || side.mode == 2;
            if (!read && kind != Kind.THERMODYNAMIC_CONDUCTOR && role != Role.CHANNEL) {
                face = select(pipe, kind, player, ctx.getClickedFace());
                if (face == null) return message(player, "face");
                int mode = config.ports[face.ordinal()].mode;
                if (role == Role.FOLLOW && old.equals(name) && source) return message(player, "same");
                modeChanged = mode != (send ? 1 : 3);
                config.ports[face.ordinal()].mode = send ? 1 : 3;
            }
            if (!read && (!config.rules.isEmpty() || state != null && !state.pending.isEmpty())) return message(player, "busy");
        } else {
            var radio = control.radio;
            if (port == null) {
                for (var candidate : Port.values()) {
                    if (!radio.supports(candidate)) continue;
                    if (read) {
                        if (radio.name(candidate).isEmpty()) continue;
                        if (port != null) return message(player, "choose");
                    } else {
                        if (candidate.kind() != (kind == null ? Kind.LOGISTICAL_TRANSPORTER : kind) || candidate.sends() != send) continue;
                        if (role == Role.CHANNEL) return message(player, "choose");
                        port = candidate;
                        break;
                    }
                    port = candidate;
                }
            }
            if (port == null || !radio.supports(port)) return message(player, read ? "empty" : "choose");
            if (!read && kind != null && port.kind() != kind) return message(player, "wrong");
            kind = port.kind();
            source = port.sends();
            if (!read && role == Role.FOLLOW) {
                for (Port other : Port.values()) {
                    if (other.sends() && other.kind() == kind && !name.isEmpty() && name.equals(radio.name(other)))
                        return message(player, "same");
                }
            }
            old = radio.name(port);
        }
        if (read) {
            if (old.isBlank()) return message(player, "empty");
            save(stack, old, kind, source ? Role.FOLLOW : Role.SEND, null);
            return message(player, "copied", old);
        }

        if ((role==Role.SEND || role==Role.RECEIVE) && name.isBlank()) return message(player,"select");
        if (!old.isEmpty() && name.isEmpty()) return message(player, "existing");
        if (name.isBlank()) name = "MA-" + UUID.randomUUID().toString().substring(0, 8);
        if (!old.isEmpty() && !old.equals(name)) {
            var change = new Change(GlobalPos.of(level.dimension(), pos.immutable()), pipe == null ? port.ordinal()
                  : face == null ? -1 : face.ordinal(), revision, old, name, role, kind);
            long tick = level.getGameTime();
            if (previous == null || !previous.change.equals(change) || tick - previous.tick > 60 || tick - previous.tick < 6) {
                confirmations.put(player, new Pending(change, tick));
                return message(player, "confirm", old, name);
            }
        }
        boolean ok;
        if (pipe != null) {
            boolean stateEnabled = config.enabled;
            config.enabled = config.wireless = true;
            config.frequency = name;
            ok = old.equals(name) && !modeChanged && stateEnabled || PipelineRouting.apply(pipe, config, owner);
        } else {
            ok = old.equals(name) || control.radio.configurePort(owner, port, old, name);
            send = source;
        }
        if (!ok) return message(player, "busy");
        boolean advance = role == Role.AUTO && send;
        save(stack, name, kind, advance ? Role.FOLLOW : role, advance ? null : port(data));
        if (face != null) {
            var side = Component.translatable("gui.mekanismarmory.pipe.side." + face.getName());
            return message(player, send ? "pipe_send" : "pipe_receive", side, name);
        }
        return message(player, pipe != null ? "linked" : send ? "sent" : "received", name);
    }

    private static Direction select(TileEntityTransmitter tile, Kind kind, Player player, Direction clicked) {
        var hit = tile.getSideLookingAt(player);
        // Prefer a connected arm or the sole existing endpoint. A bare pipe can be
        // configured before either machine is placed, without polling for neighbours.
        if (hit != null && PipeIO.handler(tile, hit, kind) != null) return hit;
        if (clicked != hit && PipeIO.handler(tile, clicked, kind) != null) return clicked;
        Direction only = null;
        for (var d : Direction.values()) {
            if (d == hit || d == clicked || PipeIO.handler(tile, d, kind) == null) continue;
            if (only != null) return null;
            only = d;
        }
        return only == null ? clicked : only;
    }
}
