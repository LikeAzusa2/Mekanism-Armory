package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import java.util.*;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;

/** Last known bindings only. No world, tile or inventory references survive an unload. */
public final class WirelessDirectory extends SavedData {
    private static final Factory<WirelessDirectory> FACTORY = new Factory<>(WirelessDirectory::new,WirelessDirectory::load);
    private static final Comparator<GlobalPos> LOCATION = Comparator
          .comparing((GlobalPos p) -> p.dimension().location()).thenComparingInt(p -> p.pos().getX())
          .thenComparingInt(p -> p.pos().getY()).thenComparingInt(p -> p.pos().getZ());
    private static final int PAGE_SIZE=5;
    private record Channel(String name, String kind) {}
    private record Binding(UUID owner,Channel channel) {}

    // Rebuild just the changed list on the next request. Refreshes read five entries by index.
    private static final class Index<K,V> {
        final Map<K,V> entries;
        List<K> keys;
        List<K> pinnedOrder;

        Index(Comparator<K> order) { entries=new TreeMap<>(order); }

        List<K> ordered() {
            if (keys==null) {
                keys=List.copyOf(entries.keySet());
                pinnedOrder=null;
            }
            return keys;
        }
    }

    // Explicit channels exist before their first endpoint. They never create a live routing group.
    private final Map<UUID,Set<Channel>> created=new HashMap<>();

    static boolean reserve(MinecraftServer server, UUID owner, Kind kind, String name, boolean remove) {
        var directory=get(server);
        var key=new Channel(name,kind.id);
        var binding=new Binding(owner,key);
        var channels=directory.players.get(owner);
        var group=channels==null?null:channels.entries.get(key);
        var saved=directory.created.get(owner);
        if (remove) {
            if (group==null || !group.entries.isEmpty() || saved==null || !saved.remove(key)) return false;
            if (saved.isEmpty()) directory.created.remove(owner);
            directory.labels.remove(binding);
            directory.favorites.remove(binding);
            directory.prune(binding);
        } else {
            if (group!=null) return true;
            if (saved!=null && saved.size()>=128) return false;
            directory.created.computeIfAbsent(owner,id->new HashSet<>()).add(key);
            directory.ensure(binding);
        }
        directory.setDirty();
        return true;
    }

    private final Set<Binding> favorites=new HashSet<>();
    private final Map<Binding,String> labels=new HashMap<>();

    // Display names never change the key used by offline endpoints or routing rules.
    static void label(MinecraftServer server,UUID owner,String kind,String name,String value) {
        var directory=get(server);
        var index=directory.players.get(owner);
        var key=new Channel(name,kind);
        if (index==null || !index.entries.containsKey(key) || value.length()>24 ||
              !value.chars().allMatch(c->c>=32 && c!=127 && c!=167)) return;
        var binding=new Binding(owner,key);
        String label=value.strip();
        if (label.isEmpty() || label.equals(name)) directory.labels.remove(binding);
        else directory.labels.put(binding,label);
        directory.setDirty();
    }

    // Keep the sorted index for binary prefix lookup. Build the pinned order only
    // when membership changes, never on each visible-page refresh.
    private List<Channel> channels(UUID owner,Index<Channel,?> index,String prefix) {
        var keys=index.ordered();
        if (!prefix.isEmpty()) return keys.subList(bound(keys,prefix,false),bound(keys,prefix,true));
        if (index.pinnedOrder==null) {
            var pinned=new ArrayList<Channel>();
            var others=new ArrayList<Channel>();
            for (var key:keys) (favorites.contains(new Binding(owner,key))?pinned:others).add(key);
            pinned.addAll(others);
            index.pinnedOrder=pinned;
        }
        return index.pinnedOrder;
    }

    public static void pin(MinecraftServer server,UUID owner,String kind,String name,boolean value) {
        var directory=get(server);
        var index=directory.players.get(owner);
        var key=new Channel(name,kind);
        if (index==null || !index.entries.containsKey(key)) return;
        var binding=new Binding(owner,key);
        if (value?directory.favorites.add(binding):directory.favorites.remove(binding)) {
            index.pinnedOrder=null;
            directory.byKind.get(owner).get(kind).pinnedOrder=null;
            directory.setDirty();
        }
    }

    private static int bound(List<Channel> rows,String prefix,boolean upper) {
        int lo=0,hi=rows.size();
        while (lo<hi) {
            int mid=(lo+hi)>>>1;
            String name=rows.get(mid).name;
            if (name.compareTo(prefix)<0 || upper && name.startsWith(prefix)) lo=mid+1;
            else hi=mid;
        }
        return lo;
    }

    private static <K> List<K> slice(List<K> keys,int requested,CompoundTag data) {
        int pages=Math.max(1,Math.ceilDiv(keys.size(),PAGE_SIZE));
        int page=Math.clamp(requested,0,pages-1);
        data.putInt("page",page);
        data.putInt("pages",pages);
        data.putInt("count",keys.size());
        return keys.subList(page*PAGE_SIZE,Math.min(keys.size(),(page+1)*PAGE_SIZE));
    }

    private final Map<GlobalPos,Set<Binding>> locations=new HashMap<>();
    private final Map<UUID,Index<Channel,Index<GlobalPos,Boolean>>> players=new HashMap<>();

    private static WirelessDirectory get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY,"mekanismarmory_wireless");
    }

    static void remember(TileEntityTransmitter tile,PipeState state) {
        if (state.owner==null || Wireless.tier(tile)==0 || !(tile.getLevel() instanceof ServerLevel level)) return;
        var key=new Channel(state.config.frequency,PipelineRouting.kind(tile).id);
        var pos=GlobalPos.of(level.dimension(),tile.getBlockPos().immutable());
        var directory=get(level.getServer());
        var binding=new Binding(state.owner,key);
        if (!Set.of(binding).equals(directory.locations.get(pos))) {
            directory.remove(pos);
            directory.put(pos,binding);
            directory.setDirty();
        }
    }

    static void rememberFactory(FactoryRadio.Endpoint ep) {
        var level=(ServerLevel)ep.host.getLevel();
        var directory=get(level.getServer());
        var pos=GlobalPos.of(level.dimension(),ep.host.getBlockPos());
        if(directory.put(pos,new Binding(ep.state.owner,new Channel(ep.name,ep.kind.id))))directory.setDirty();
    }

    static void forgetFactory(TileEntityConfigurableMachine tile) {
        if(tile.getLevel() instanceof ServerLevel level) {
            var directory=get(level.getServer());
            if(directory.remove(GlobalPos.of(level.dimension(),tile.getBlockPos())))directory.setDirty();
        }
    }

    static void forget(TileEntityTransmitter tile) {
        if (!(tile.getLevel() instanceof ServerLevel level)) return;
        var directory=get(level.getServer());
        if (directory.remove(GlobalPos.of(level.dimension(),tile.getBlockPos()))) directory.setDirty();
    }

    // Share endpoint groups with the main directory. Never scan unrelated resource kinds on search.
    private final Map<UUID,Map<String,Index<Channel,Index<GlobalPos,Boolean>>>> byKind=new HashMap<>();

    private boolean put(GlobalPos pos,Binding binding) {
        if (!locations.computeIfAbsent(pos,k->new HashSet<>()).add(binding)) return false;
        var group=ensure(binding);
        group.entries.put(pos,true);
        group.keys=null;
        return true;
    }

    private Index<GlobalPos,Boolean> ensure(Binding binding) {
        var channels=players.computeIfAbsent(binding.owner,k -> new Index<>(
              Comparator.comparing(Channel::name).thenComparing(Channel::kind)));
        return channels.entries.computeIfAbsent(binding.channel,k -> {
            channels.keys=null;
            var index=byKind.computeIfAbsent(binding.owner,id->new HashMap<>())
                  .computeIfAbsent(k.kind,id->new Index<>(Comparator.comparing(Channel::name)));
            var members=new Index<GlobalPos,Boolean>(LOCATION);
            index.entries.put(k,members);
            index.keys=null;
            return members;
        });
    }

    private boolean remove(GlobalPos pos) {
        var bindings=locations.remove(pos);
        if (bindings==null) return false;
        for(var binding:bindings) unlink(pos,binding);
        return true;
    }

    private void unlink(GlobalPos pos,Binding binding) {
        var channels=players.get(binding.owner);
        var group=channels.entries.get(binding.channel);
        group.entries.remove(pos);
        group.keys=null;
        if (group.entries.isEmpty() && !created.getOrDefault(binding.owner,Set.of()).contains(binding.channel)) prune(binding);
    }

    private void prune(Binding binding) {
        var channels=players.get(binding.owner);
        var types=byKind.get(binding.owner);
        var index=types.get(binding.channel.kind);
        index.entries.remove(binding.channel);
        index.keys=null;
        if (index.entries.isEmpty()) types.remove(binding.channel.kind);
        if (types.isEmpty()) byKind.remove(binding.owner);
        channels.entries.remove(binding.channel);
        channels.keys=null;
        if (channels.entries.isEmpty()) players.remove(binding.owner);
    }

    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider lookup) {
        var list=new ListTag();
        locations.forEach((pos,bindings) -> bindings.forEach(binding -> {
            var row=new CompoundTag();
            row.putUUID("owner",binding.owner);
            row.putString("name",binding.channel.name);
            row.putString("kind",binding.channel.kind);
            row.putString("dim",pos.dimension().location().toString());
            row.putLong("pos",pos.pos().asLong());
            list.add(row);
        }));
        tag.put("bindings",list);
        var pinned=new ListTag();
        var preferences=new HashSet<>(favorites);
        preferences.addAll(labels.keySet());
        created.forEach((owner,keys)->keys.forEach(key->preferences.add(new Binding(owner,key))));
        for (var b:preferences) {
            var row=new CompoundTag();
            row.putUUID("owner",b.owner);
            row.putString("kind",b.channel.kind);
            row.putString("name",b.channel.name);
            row.putBoolean("pin",favorites.contains(b));
            if (created.getOrDefault(b.owner,Set.of()).contains(b.channel)) row.putBoolean("created",true);
            if (labels.containsKey(b)) row.putString("label",labels.get(b));
            pinned.add(row);
        }
        tag.put("favorites",pinned);
        return tag;
    }

    private static WirelessDirectory load(CompoundTag tag,HolderLookup.Provider lookup) {
        var directory=new WirelessDirectory();
        for (var e:tag.getList("bindings",Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)e;
            var dim=ResourceKey.create(Registries.DIMENSION,ResourceLocation.parse(row.getString("dim")));
            var channel=new Channel(row.getString("name"),row.getString("kind"));
            directory.put(GlobalPos.of(dim,BlockPos.of(row.getLong("pos"))),new Binding(row.getUUID("owner"),channel));
        }
        for (var e:tag.getList("favorites",Tag.TAG_COMPOUND)) {
            var row=(CompoundTag)e;
            var binding=new Binding(row.getUUID("owner"),new Channel(row.getString("name"),row.getString("kind")));
            if (row.getBoolean("created")) {
                directory.created.computeIfAbsent(binding.owner,id->new HashSet<>()).add(binding.channel);
                directory.ensure(binding);
            }
            if (row.getBoolean("pin")) directory.favorites.add(binding);
            if (row.contains("label")) directory.labels.put(binding,row.getString("label"));
        }
        return directory;
    }

    // Only on explicit creation, not on tick or page refresh.
    static int pageOf(MinecraftServer server, UUID owner, Kind kind, String name) {
        var directory=get(server);
        return directory.channels(owner,directory.players.get(owner),"").indexOf(new Channel(name,kind.id))/PAGE_SIZE;
    }

    public static CompoundTag page(MinecraftServer server,UUID owner,String kind,String name,int page) {
        return page(server,owner,kind,name,page,"");
    }

    public static CompoundTag page(MinecraftServer server,UUID owner,String kind,String name,int page,String prefix) {
        var data=new CompoundTag();
        var rows=new ListTag();
        data.put("rows",rows);
        data.putInt("pages",1);
        data.putString("name",name);
        data.putString("kind",kind);
        var channels=get(server).players.get(owner);
        if (channels==null) return data;
        if (name.isEmpty()) {
            var directory=get(server);
            var ordered=directory.channels(owner,channels,prefix);
            for (var key:slice(ordered,page,data)) {
                var row=new CompoundTag();
                row.putString("name",key.name);
                row.putString("kind",key.kind);
                row.putInt("size",channels.entries.get(key).entries.size());
                var binding=new Binding(owner,key);
                if (directory.favorites.contains(binding)) row.putBoolean("pinned",true);
                if (directory.labels.containsKey(binding)) row.putString("label",directory.labels.get(binding));
                rows.add(row);
            }
        } else {
            var group=channels.entries.get(new Channel(name,kind));
            if (group!=null) for (var pos:slice(group.ordered(),page,data)) {
                var row=new CompoundTag();
                row.putString("dim",pos.dimension().location().toString());
                row.putLong("pos",pos.pos().asLong());
                describe(server,owner,kind,name,pos,row);
                rows.add(row);
            }
        }
        return data;
    }

    // Bounded probes: five rows, at most five loaded endpoints per row. Larger groups
    // remain selectable but incomplete evidence never produces an automatic suggestion.
    public static CompoundTag choices(ServerLevel level,BlockPos origin,UUID owner,String kind,int tier,boolean sending,
                               String prefix,int page,String current) {
        var data=new CompoundTag();
        var rows=new ListTag();
        data.put("rows",rows);
        data.putInt("pages",1);
        var types=get(level.getServer()).byKind.get(owner);
        var index=types==null?null:types.get(kind);
        if(index==null)return data;
        var keys=get(level.getServer()).channels(owner,index,prefix);
        var local=GlobalPos.of(level.dimension(),origin);
        if(!current.isEmpty()) {
            var members=index.entries.get(new Channel(current,kind));
            if(members!=null)data.put("live",inspect(level,owner,local,kind,current,tier,sending,members));
        }

        for(var key:slice(keys,page,data)) {
            var row=key.name.equals(current)&&data.contains("live")?data.getCompound("live").copy():
                  inspect(level,owner,local,kind,key.name,tier,sending,index.entries.get(key));
            row.putString("name",key.name);
            rows.add(row);
        }
        return data;
    }

    private static CompoundTag inspect(ServerLevel level,UUID owner,GlobalPos origin,String kind,String name,
                                      int tier,boolean sending,Index<GlobalPos,Boolean> members) {
        var result=new CompoundTag();
        int size=members.entries.size(), best=0;
        result.putInt("size",size);
        if(members.entries.containsKey(origin)) {
            var local=new CompoundTag();
            describe(level.getServer(),owner,kind,name,origin,local);
            result.putDouble("rate",local.getDouble("rate"));
            result.putString("localReason",local.getString("reason"));
        }
        // No sorted snapshot of a potentially huge group is needed for the quick view.
        int checked=0;
        for(var p:members.entries.keySet()) {
            if(p.equals(origin))continue;
            if(checked++==PAGE_SIZE)break;
            var info=new CompoundTag();
            describe(level.getServer(),owner,kind,name,p,info);
            boolean remote=!p.dimension().equals(origin.dimension());
            String status;
            int rank;
            if(remote && (tier<2 || info.getBoolean("online") && info.getInt("tier")<2)) {status="range";rank=1;}
            else if(!info.getBoolean("online")) {status=info.getBoolean("disabled")?"radio_disabled":"offline";rank=2;}
            else if(!info.getBoolean(sending?"receives":"sends")) {status="wrong_way";rank=3;}
            else {status="ready";rank=4;}
            if(rank>best) {
                best=rank;
                result.putString("state",status);
                result.putString("peer",info.getString("block"));
                result.putString("reason",info.getString("reason"));
                if(rank==4)break;
            }
        }
        if(size>PAGE_SIZE && best<4)result.putString("state","more_peers");
        return result;
    }

    private static void describe(MinecraftServer server,UUID owner,String kind,String name,GlobalPos location,CompoundTag row) {
        var level=server.getLevel(location.dimension());
        var pos=location.pos();
        if (level==null) return;
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk==null)return;
        var entity=chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK);
        if(entity instanceof TileEntityConfigurableMachine factory && FactoryControl.get(factory)!=null) {
            var ep=FactoryControl.get(factory).radio.find(owner,kind,name);
            if(ep!=null && ep.online()){
                row.putBoolean("online",true);
                row.putBoolean("factory",true);
                row.putString("block",factory.getBlockState().getBlock().getDescriptionId());
                row.putInt("tier",ep.tier());
                for(var port:ep.ports)row.putBoolean(port.sends()?"sends":"receives",true);
                var ctrl=FactoryControl.get(factory);
                if(ctrl.extension!=null && ctrl.extension.process().equals("washing") &&
                      ep.ports.contains(FactoryRadio.Port.GAS_OUTPUT) && factory.getFluidTanks(null).getFirst().isEmpty())
                    row.putString("reason","dry");
                if(ctrl.extension!=null && ctrl.extension.process().equals("crystallizing")
                      && ep.ports.contains(FactoryRadio.Port.CHEMICAL) && !ctrl.outputs.isEmpty()
                      && ctrl.outputs.stream().allMatch(slot->!slot.isEmpty() && slot.getCount()>=slot.getLimit(slot.getStack())))
                    row.putString("reason","full");
                row.putDouble("rate",ep.state.throughput(server.getTickCount()));
            }
            return;
        }
        if(!(entity instanceof TileEntityTransmitter tile))return;
        var s=PipeState.find(tile);
        if (s==null || !owner.equals(s.owner) || !s.config.wireless || !name.equals(s.config.frequency)
              || !kind.equals(PipelineRouting.kind(tile).id)) return;
        if (!s.config.enabled) row.putBoolean("disabled",true);
        else if (s.channel!=null && Wireless.ticking(tile)) {
            row.putBoolean("online",true);
            row.putInt("tier",Wireless.tier(tile));
            row.putString("block",tile.getBlockState().getBlock().getDescriptionId());
            for(var face:s.config.ports) {
                if(face.mode==1 || face.mode==2)row.putBoolean("sends",true);
                if(face.mode==3)row.putBoolean("receives",true);
            }
            if (PipelineRouting.kind(tile)==Kind.THERMODYNAMIC_CONDUCTOR) {
                row.putBoolean("sends",true);
                row.putBoolean("receives",true);
                row.putDouble("rate",s.heatRate(server.getTickCount()));
            } else row.putDouble("rate",s.throughput(server.getTickCount()));
        }
    }
}
