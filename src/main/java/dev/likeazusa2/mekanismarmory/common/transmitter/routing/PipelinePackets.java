package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.*;
import dev.likeazusa2.mekanismarmory.common.factory.AlloyFactoryMenu;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import mekanism.api.security.IBlockSecurityUtils;
import mekanism.common.content.network.transmitter.ThermodynamicConductor;
import mekanism.common.item.ItemConfigurator;
import mekanism.common.registries.MekanismItems;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public record PipelinePackets(BlockPos pos, Direction side, String action, CompoundTag data) implements CustomPacketPayload {
    private static final Type<PipelinePackets> TYPE = new Type<>(MekanismArmory.id("pipeline"));
    private static final StreamCodec<FriendlyByteBuf,PipelinePackets> CODEC = StreamCodec.of((buf,p) -> {
        buf.writeBlockPos(p.pos);
        buf.writeEnum(p.side);
        buf.writeUtf(p.action,12);
        buf.writeNbt(p.data);
    },buf -> new PipelinePackets(buf.readBlockPos(),buf.readEnum(Direction.class),buf.readUtf(12),
          (CompoundTag)Objects.requireNonNull(buf.readNbt(NbtAccounter.create(512*1024L)))));
    private record Session(java.lang.ref.WeakReference<net.minecraft.world.level.block.entity.BlockEntity> tile, long token, long refresh) {}
    private static final Map<ServerPlayer,Session> OPEN = new WeakHashMap<>();

    public Type<PipelinePackets> type() { return TYPE; }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playBidirectional(TYPE,CODEC,(packet,ctx) -> {
            if (ctx.player() instanceof ServerPlayer player) packet.handle(player);
            else Client.accept(packet);
        });
    }

    private static final class Client {
        static void accept(PipelinePackets packet) {
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (packet.action.equals("linker")) {
                mc.setScreen(new dev.likeazusa2.mekanismarmory.client.machine.GuiWirelessLinker(packet.data));
            } else if (packet.action.equals("picker")) {
                if (mc.screen instanceof dev.likeazusa2.mekanismarmory.client.machine.GuiAlloyFactory factory)
                    factory.channels(packet.pos,packet.data);
                else if(mc.screen instanceof dev.likeazusa2.mekanismarmory.client.machine.GuiPipeline screen
                      && screen.pos().equals(packet.pos))screen.channels(packet.data);
            } else if (packet.action.equals("factory")) {
                if (mc.screen instanceof dev.likeazusa2.mekanismarmory.client.machine.GuiAlloyFactory factory)
                    factory.receive(packet.pos,packet.data);
            } else if (packet.action.equals("links")) {
                dev.likeazusa2.mekanismarmory.client.machine.PipeMarker.accept(packet.data);
            } else if (packet.action.equals("show")) {
                mc.setScreen(new dev.likeazusa2.mekanismarmory.client.machine.GuiPipeline(packet.pos,packet.side,packet.data));
            } else if (mc.screen instanceof dev.likeazusa2.mekanismarmory.client.machine.GuiPipeline screen
                  && screen.pos().equals(packet.pos)) {
                if (packet.action.equals("directory")) screen.updateDirectory(packet.data);
                else screen.update(packet.data);
            }
        }
    }

    public static void open(BlockPos pos, Direction side) {
        PacketDistributor.sendToServer(new PipelinePackets(pos,side,"open",new CompoundTag()));
    }

    public static void request(BlockPos pos, String action, CompoundTag snapshot, PipeConfig edited) {
        var data = new CompoundTag();
        data.putLong("token",snapshot.getLong("token"));
        data.putInt("revision",snapshot.getInt("revision"));
        if (action.equals("apply") || action.equals("preview")) data.put("config",edited.write());
        PacketDistributor.sendToServer(new PipelinePackets(pos,Direction.UP,action,data));
    }

    public static void picker(BlockPos pos,long token,CompoundTag query) {
        query.putLong("token",token);
        PacketDistributor.sendToServer(new PipelinePackets(pos,Direction.UP,"picker",query));
    }

    public static void directory(BlockPos pos,long token,String kind,String name,int page,int request,String prefix,int overview,Boolean pin,String label) {
        var data=new CompoundTag();
        data.putLong("token",token);
        data.putString("kind",kind);
        data.putString("name",name);
        data.putInt("page",page);
        data.putInt("request",request);
        data.putString("prefix",prefix);
        data.putInt("overview",overview);
        if (pin!=null) data.putBoolean("pin",pin);
        if (label!=null) data.putString("label",label);
        PacketDistributor.sendToServer(new PipelinePackets(pos,Direction.UP,"directory",data));
    }

    @SubscribeEvent
    public static void interact(PlayerInteractEvent.RightClickBlock event) {
        var player = event.getEntity();
        if (player.isSpectator() || player.isShiftKeyDown() || !(event.getItemStack().getItem() instanceof ItemConfigurator tool)
              || !tool.getMode(event.getItemStack()).isConfigurating()
              || !(event.getLevel().getBlockEntity(event.getPos()) instanceof TileEntityTransmitter tile)
              || PipelineRouting.kind(tile) == null) return;
        var state = PipeState.find(tile);
        var hit = tile.getSideLookingAt(player);
        if (hit != null && (state == null || !state.config.enabled || state.config.ports[hit.ordinal()].mode == 0)) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (player instanceof ServerPlayer server) {
            new PipelinePackets(event.getPos(),event.getHitVec().getDirection(),"open",new CompoundTag()).handle(server);
        }
    }

    public static void links(BlockPos anchor,long token,String dimension,String kind,String name,int request) {
        var data=new CompoundTag();
        data.putLong("token",token);
        data.putString("dimension",dimension);
        data.putString("kind",kind);
        data.putString("name",name);
        data.putInt("request",request);
        PacketDistributor.sendToServer(new PipelinePackets(anchor,Direction.UP,"links",data));
    }

    // Waypoints outlive the screen and may be in another level. Only the owner's live
    // endpoint can be inspected. All edits still require the local tool and reach checks.
    private static final Map<ServerPlayer,Integer> LAST_LINKS=new WeakHashMap<>();

    private void showLinks(ServerPlayer player) {
        var session=OPEN.get(player);
        if (player.isSpectator() || !player.mayBuild() || session==null || session.token!=data.getLong("token")) return;
        var server=player.serverLevel().getServer();
        int now=server.getTickCount();
        if (now-LAST_LINKS.getOrDefault(player,now-5)<5) return;
        LAST_LINKS.put(player,now);
        String dim=data.getString("dimension"),kind=data.getString("kind"),name=data.getString("name");
        if (dim.length()>256 || kind.length()>32 || name.length()>24) return;
        var id=ResourceLocation.tryParse(dim);
        if (id==null) return;
        var level=server.getLevel(ResourceKey.create(Registries.DIMENSION,id));
        var reply=level==null ? new CompoundTag() : WirelessLinks.snapshot(level,pos,player.getUUID(),kind,name);
        reply.putInt("request",data.getInt("request"));
        reply.putLong("token",session.token);
        PacketDistributor.sendToPlayer(player,new PipelinePackets(pos,Direction.UP,"links",reply));
    }

    public static void factory(BlockPos pos,int menu,String command,CompoundTag settings) {
        settings.putString("command",command);
        settings.putInt("menu",menu);
        PacketDistributor.sendToServer(new PipelinePackets(pos,Direction.UP,"factory",settings));
    }

    private static final Map<ServerPlayer,Integer> LAST_PICKER=new WeakHashMap<>();

    private void picker(ServerPlayer player,int tier,String kind,boolean sending,String current,long token) {
        int now=player.getServer().getTickCount();
        String prefix=data.getString("prefix"),name=data.getString("details");
        if(tier<1 || prefix.length()>24 || name.length()>24 || LAST_PICKER.getOrDefault(player,now-1)==now)return;
        LAST_PICKER.put(player,now);
        new dev.likeazusa2.mekanismarmory.common.codex.CodexProgress(player).discover("ch3_wireless");
        var result=name.isEmpty()?WirelessDirectory.choices(player.serverLevel(),pos,player.getUUID(),kind,tier,
              sending,prefix,data.getInt("page"),current):
              WirelessDirectory.page(player.getServer(),player.getUUID(),kind,name,data.getInt("page"));
        result.putInt("request",data.getInt("request"));
        result.putLong("token",token);
        result.putInt("menu",data.getInt("menu"));
        PacketDistributor.sendToPlayer(player,new PipelinePackets(pos,side,"picker",result));
    }

    private void factory(ServerPlayer player) {
        if (!(player.containerMenu instanceof AlloyFactoryMenu menu) || menu.containerId!=data.getInt("menu")
              || !menu.stillValid(player) || !menu.canPlayerAccess(player)) return;
        var tile=menu.getTileEntity();
        if (tile.isRemoved() || !tile.getBlockPos().equals(pos) || tile.getLevel()!=player.serverLevel()) return;
        var control=FactoryControl.get(tile);
        if(control==null)return;
        boolean edit=!player.isSpectator() && player.mayBuild() && player.serverLevel().mayInteract(player,pos)
              && IBlockSecurityUtils.INSTANCE.canAccess(player,player.serverLevel(),pos,tile);
        String command=data.getString("command");
        FactoryRadio.Port port=null;
        for(var p:FactoryRadio.Port.values())if(p.key.equals(data.getString("port")))port=p;
        if(command.equals("picker")) {
            if(edit && port!=null && control.radio.supports(port) && control.radio.canEdit(player.getUUID())) {
                var session=OPEN.get(player);
                if(session==null || session.tile.get()!=tile) {
                    session=new Session(new java.lang.ref.WeakReference<>(tile),player.getRandom().nextLong(),0);
                    OPEN.put(player,session);
                }
                picker(player,control.radio.tier(),port.kind().id,port.sends(),control.radio.name(port),session.token);
            }
            return;
        }
        boolean accepted=false;
        if (edit) switch(command) {
            case "port" -> {
                if(port!=null && data.contains("value",Tag.TAG_STRING) && data.contains("expected",Tag.TAG_STRING))
                    accepted=control.radio.configurePort(player.getUUID(),port,data.getString("expected"),data.getString("value"));
            }
            case "group" -> {
                if(tile instanceof FactoryControl.More m && control.extension.groupedInputs()
                      && m.isSorting()!=data.getBoolean("grouped"))m.toggleSorting();
            }
            case "sort" -> {if(tile instanceof FactoryControl.More m)m.toggleSorting();}
            case "batch" -> control.setMultiplier(data.getInt("multiplier"));
            case "wireless" -> control.radio.configure(player.getUUID(),data);
        }
        var reply=control.save(false);
        reply.putInt("effective",control.displayLimit());
        reply.putInt("stacks",dev.likeazusa2.mekanismarmory.common.factory.FactoryStacking.count(tile));
        reply.putString("reply",command);
        if(command.equals("port"))reply.putBoolean("accepted",accepted);
        if(tile instanceof FactoryControl.More m)reply.putBoolean("sorting",m.isSorting());
        boolean own=control.radio.canEdit(player.getUUID());
        if (!own) {
            for(var p:FactoryRadio.Port.values())reply.remove(p.key);
            reply.remove("radioOwner");
        }
        reply.putBoolean("edit",edit);
        reply.putBoolean("radio",edit && own);
        reply.putInt("menu",menu.containerId);
        PacketDistributor.sendToPlayer(player,new PipelinePackets(pos,Direction.UP,"factory",reply));
    }

    private void handle(ServerPlayer player) {
        if (action.equals("linkEdit")) {
            WirelessLinker.edit(player, data);
            return;
        }
        if (action.equals("factory")) {
            factory(player);
            return;
        }
        if (action.equals("links")) {
            showLinks(player);
            return;
        }
        var world = player.serverLevel();
        if (player.isSpectator() || !player.mayBuild() || !player.isHolding(MekanismItems.CONFIGURATOR.value())
              || !player.canInteractWithBlock(pos,1) || !world.hasChunkAt(pos) || !world.mayInteract(player,pos)
              || !(world.getBlockEntity(pos) instanceof TileEntityTransmitter tile) || PipelineRouting.kind(tile) == null
              || !IBlockSecurityUtils.INSTANCE.canAccess(player,world,pos,tile)) return;
        if (!Wireless.canEdit(tile,player.getUUID())) {
            if (action.equals("open")) player.displayClientMessage(net.minecraft.network.chat.Component.translatable("pipe.mekanismarmory.private"), true);
            return;
        }
        long now = world.getGameTime();
        Session session = OPEN.get(player);
        boolean open = action.equals("open");
        if (open) {
            session = new Session(new java.lang.ref.WeakReference<>(tile),player.getRandom().nextLong(),now-20);
            OPEN.put(player,session);
        } else if (session == null || session.tile.get()!=tile || session.token != data.getLong("token")) return;
        String result = "";
        CompoundTag preview = null;
        var state = PipeState.find(tile);
        int revision = state == null ? 0 : state.revision;
        switch (action) {
            case "open" -> {}
            case "quick" -> {
                if(now-session.refresh<5 || Wireless.tier(tile)==0)return;
                OPEN.put(player,new Session(session.tile,session.token,now));
            }
            case "refresh" -> {
                if (now - session.refresh < 5) return;
                OPEN.put(player,new Session(session.tile,session.token,now));
            }
            case "picker" -> {
                picker(player,Wireless.tier(tile),PipelineRouting.kind(tile).id,data.getBoolean("sending"),
                      state!=null && state.config.wireless?state.config.frequency:"",session.token);
                return;
            }
            case "directory" -> {
                if (Wireless.tier(tile)==0 || session.refresh==now || data.getString("kind").length()>32
                      || data.getString("name").length()>24 || data.getString("prefix").length()>24) return;
                OPEN.put(player,new Session(session.tile,session.token,now));
                var server=world.getServer();
                var owner=player.getUUID();
                String kind=data.getString("kind"), name=data.getString("name");
                if (data.contains("label")) WirelessDirectory.label(server,owner,kind,name,data.getString("label"));
                if (data.contains("pin")) WirelessDirectory.pin(server,owner,kind,name,data.getBoolean("pin"));
                var directory=WirelessDirectory.page(server,owner,"","",data.getInt("overview"),data.getString("prefix"));
                var rows=directory.getList("rows",Tag.TAG_COMPOUND);
                if (name.isEmpty() && !rows.isEmpty()) {
                    var first=rows.getCompound(0);
                    kind=first.getString("kind");
                    name=first.getString("name");
                }
                if (!name.isEmpty()) directory.put("selected",WirelessDirectory.page(server,owner,kind,name,data.getInt("page")));
                directory.putLong("token",session.token);
                directory.putInt("request",data.getInt("request"));
                PacketDistributor.sendToPlayer(player,new PipelinePackets(pos,side,"directory",directory));
                return;
            }
            case "return" -> result = RouteEngine.returnPending(tile,state) ? "returned" : "blocked";
            case "apply", "preview" -> {
                if (!data.contains("config",Tag.TAG_COMPOUND) || data.sizeInBytes() > 100_000) return;
                try {
                    var cfg = PipeConfig.read(data.getCompound("config"));
                    if (action.equals("preview")) preview = RouteEngine.preview(tile,cfg);
                    else if (revision != data.getInt("revision")) result = "stale";
                    else result = PipelineRouting.apply(tile,cfg,player.getUUID()) ? "applied" : "invalid";
                } catch (IllegalArgumentException invalid) { result = "invalid"; }
            }
            default -> {return;}
        }
        boolean full=!action.equals("quick") && (!open || Wireless.tier(tile)==0);
        var reply=snapshot(tile,full,full || open || revision!=data.getInt("revision"));
        reply.putLong("token",session.token);
        if (!result.isEmpty()) reply.putString("result","pipe.mekanismarmory."+result);
        if (preview!=null) reply.put("preview",preview);
        PacketDistributor.sendToPlayer(player,new PipelinePackets(pos,side,open?"show":"update",reply));
    }

    private static CompoundTag snapshot(TileEntityTransmitter tile,boolean full,boolean sendConfig) {
        var state = PipeState.find(tile);
        if (state == null) state = new PipeState();
        var data = new CompoundTag();
        if(sendConfig)data.put("config",state.config.write());
        data.putInt("revision",state.revision);
        data.putInt("wirelessTier",Wireless.tier(tile));
        if(full)data.putInt("peers",Wireless.peers(tile,state));
        data.putString("kind", PipelineRouting.kind(tile).id);
        var targets = new ListTag();
        if(full)for (var end : PipelineRouting.targets(tile,state)) {
            if (targets.size() >= 256) break;
            if (!end.valid(tile)) continue;
            var t = new CompoundTag();
            t.putString("id",end.id());
            t.putString("name",end.port().name);
            t.putString("group",end.port().group);
            t.putString("side",end.side().getName());
            if (end.host().getLevel()!=tile.getLevel()) t.putString("dimension",end.host().getLevel().dimension().location().toString());
            var p = end.host().getBlockPos();
            t.putInt("x",p.getX());
            t.putInt("y",p.getY());
            t.putInt("z",p.getZ());
            targets.add(t);
        }
        data.put("targets",targets);
        var neighbors = new ListTag();
        var faceInfo = new ListTag();
        for (var face : PipelineRouting.SIDES) {
            var p = tile.getBlockPos().relative(face);
            var world = tile.getLevel();
            faceInfo.add(StringTag.valueOf(describe(tile,face,full)));
            neighbors.add(StringTag.valueOf(world.hasChunkAt(p) ? world.getBlockState(p).getBlock().getDescriptionId() : "pipe.mekanismarmory.unloaded"));
        }
        data.put("neighbors",neighbors);
        data.put("faceInfo",faceInfo);
        data.putString("lastResource",state.lastResource);
        data.putString("lastTarget",state.lastTarget);
        if (state.lastFace != null) data.putString("lastFace",state.lastFace.getName());
        data.putString("status","pipe.mekanismarmory."+state.status);
        data.putLong("rate",tile.getTransmitter() instanceof ThermodynamicConductor heat ? (long)heat.buffer.getTemperature() : state.throughput(tile.getLevel().getServer().getTickCount()));
        data.putInt("pending",state.pending.size());
        data.putString("info",state.pending.isEmpty() ? "" : state.pending.getFirst().id()+" × "+state.pending.getFirst().amount());
        return data;
    }

    // Only queried while the menu is open. Bound the inspection even on large inventories.
    private static String describe(TileEntityTransmitter tile, Direction face, boolean full) {
        var level = tile.getLevel();
        var pos = tile.getBlockPos().relative(face);
        if (!level.hasChunkAt(pos) || level.isEmptyBlock(pos)) return "";
        if (tile.getTransmitter() instanceof ThermodynamicConductor) {
            var heat = level.getCapability(mekanism.common.capabilities.Capabilities.HEAT,pos,face.getOpposite());
            return heat == null ? "pipe.mekanismarmory.no_access" : (long)heat.getTotalTemperature()+" K";
        }
        var handler = PipeIO.handler(tile,face,PipelineRouting.kind(tile));
        if (handler == null) return level.getBlockEntity(pos) instanceof TileEntityTransmitter other
              && other.getTransmitter().getTransmitterNetwork()!=null
              && other.getTransmitter().getTransmitterNetwork()==tile.getTransmitter().getTransmitterNetwork()
              ? "pipe.mekanismarmory.trunk" : "pipe.mekanismarmory.no_access";
        if(!full)return "available";
        int slots = PipeIO.slots(handler);
        for (int i=0;i<Math.min(64,slots);i++) {
            var batch=Shipment.of(face,PipeIO.stack(handler,i));
            if (batch.amount()>0) return batch.id()+" × "+batch.amount();
        }
        return slots>64 ? "pipe.mekanismarmory.large" : "pipe.mekanismarmory.empty";
    }
}
