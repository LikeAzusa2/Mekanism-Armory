package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier;
import java.util.*;
import mekanism.common.content.network.transmitter.ThermodynamicConductor;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** Server-local, private channels. Only ticking endpoints register; never request a chunk ticket. */
final class Wireless {
    private record Key(UUID owner, Kind kind, String frequency) {}
    private static final Map<MinecraftServer,Map<Key,Channel>> CHANNELS = new WeakHashMap<>();

    // A Phase sender sees only its level. A Singularity sender can also see
    // remote Singularity ports. Mixed input/output tiles must exclude themselves.
    private record Scope(ServerLevel level, int tier) {}
    static final class Routes {
        int nextReceiver;
        final List<PipelineRouting.End> ends;
        final RouteEngine.Selection automatic;
        // A group appears at most once per output. Only keep groups that exist,
        // so reconfiguring inputs cannot grow this index without bound.
        final Map<String,List<PipelineRouting.End>> groups = new HashMap<>();
        final Map<String,RouteEngine.Selection> shared = new HashMap<>();

        Routes(List<PipelineRouting.End> ends) {
            this.ends=ends;
            automatic=RouteEngine.automatic(ends);
            for (var end:ends) {
                var group=end.port().group;
                if (!group.isEmpty()) groups.computeIfAbsent("@"+group,k -> new ArrayList<>()).add(end);
            }
        }

        void bind(PipeState state) {
            state.targets=ends;
            if (state.config.rules.isEmpty()) state.selections.put(RouteEngine.AUTO,automatic);
            for (var rule:state.config.rules) {
                if (rule.strategy>1 || rule.targets.size()!=1 || !rule.overflow.isEmpty()) continue;
                String name=rule.targets.getFirst();
                var group=groups.get(name);
                if (group!=null) state.selections.put(rule,shared.computeIfAbsent(rule.strategy+name,
                      k -> RouteEngine.group(group,rule.strategy==0)));
            }
        }
    }

    static final class Channel {
        final Key key;
        final Set<TileEntityTransmitter> members = Collections.newSetFromMap(new WeakHashMap<>());
        final Set<FactoryRadio.Endpoint> factories=Collections.newSetFromMap(new WeakHashMap<>());
        final Map<Scope,Routes> byScope = new HashMap<>();
        long version, neighborVersion;
        long heatTick = Long.MIN_VALUE;
        private int nextProof;

        // A channel can have thousands of members; confirm a successful transaction once per channel, not per endpoint.
        void delivered(MinecraftServer server, int tick) {
            if (tick < nextProof) return;
            var owner = server.getPlayerList().getPlayer(key.owner);
            if (owner == null) {
                nextProof = tick + 200;
                return;
            }
            nextProof = Integer.MAX_VALUE;
            dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(owner, "ch3_wireless");
        }

        void invalidate() {
            version++;
            byScope.clear();
        }

        Channel(Key key) { this.key=key; }
    }

    static int tier(TileEntityTransmitter tile) {
        var t=ArmoryPipelines.tier(tile);
        return t==PipelineTier.SINGULARITY ? 2 : t==PipelineTier.PHASE ? 1 : 0;
    }

    static boolean canEdit(TileEntityTransmitter tile, UUID actor) {
        var state=PipeState.find(tile);
        return state==null || !state.config.wireless || actor!=null && actor.equals(state.owner);
    }

    static void join(TileEntityTransmitter tile, PipeState s) {
        if (s.owner==null || tier(tile)==0 || !(tile.getLevel() instanceof ServerLevel level)) return;
        var key=new Key(s.owner,PipelineRouting.kind(tile),s.config.frequency);
        s.channel=CHANNELS.computeIfAbsent(level.getServer(),k -> new HashMap<>()).computeIfAbsent(key,Channel::new);
        s.channel.members.add(tile);
        if (s.output || key.kind==Kind.THERMODYNAMIC_CONDUCTOR) s.channel.invalidate();
    }

    static void leave(TileEntityTransmitter tile, PipeState s) {
        var channel=s.channel;
        if (channel==null) return;
        s.channel=null;
        channel.members.remove(tile);
        if (s.output || channel.key.kind==Kind.THERMODYNAMIC_CONDUCTOR) channel.invalidate();
        if (channel.members.isEmpty() && channel.factories.isEmpty() && tile.getLevel() instanceof ServerLevel level) {
            var channels=CHANNELS.get(level.getServer());
            if (channels!=null) channels.remove(channel.key,channel);
        }
    }

    static void joinFactory(FactoryRadio.Endpoint ep) {
        var key=new Key(ep.state.owner,ep.kind,ep.name);
        var channel=CHANNELS.computeIfAbsent(ep.host.getLevel().getServer(),k->new HashMap<>()).computeIfAbsent(key,Channel::new);
        ep.state.channel=channel;
        channel.factories.add(ep);
        if (ep.state.output) channel.invalidate();
    }

    static void leaveFactory(FactoryRadio.Endpoint ep) {
        var channel=ep.state.channel;
        if(channel==null)return;
        ep.state.channel=null;
        channel.factories.remove(ep);
        if(ep.state.output) channel.invalidate();
        if(channel.members.isEmpty() && channel.factories.isEmpty()) {
            var channels=CHANNELS.get(ep.host.getLevel().getServer());
            if(channels!=null)channels.remove(channel.key,channel);
        }
    }

    static Routes factoryTargets(FactoryRadio.Endpoint ep) {
        var channel=ep.state.channel;
        var key=new Scope((ServerLevel)ep.host.getLevel(),ep.tier());
        return channel.byScope.computeIfAbsent(key,k->new Routes(collect(null,k,channel)));
    }

    static boolean ticking(TileEntityTransmitter t) {
        return t.isLoaded() && !t.isRemoved() && t.getLevel() instanceof ServerLevel level
              && level.shouldTickBlocksAt(t.getBlockPos());
    }

    static boolean compatible(TileEntityTransmitter src,TileEntityTransmitter dst) {
        return src!=dst && (src.getLevel()==dst.getLevel() || tier(src)==2 && tier(dst)==2);
    }

    static boolean linked(TileEntityTransmitter src, TileEntityTransmitter dst, PipeState out) {
        var in=PipeState.find(src);
        return in!=null && in.channel!=null && in.channel==out.channel && PipeState.find(dst)==out
              && compatible(src,dst) && ticking(src) && ticking(dst)
              && !src.getTransmitter().isRedstoneActivated() && !dst.getTransmitter().isRedstoneActivated();
    }

    static List<PipelineRouting.End> targets(TileEntityTransmitter tile,PipeState s) {
        if (s.channel==null) return List.of();
        if (s.version!=s.channel.version) {
            s.selections.clear();
            if (!s.output && s.channel.members.size()>=16) {
                var key=new Scope((ServerLevel)tile.getLevel(),tier(tile));
                var table=s.channel.byScope.computeIfAbsent(key,k -> new Routes(collect(null,k,s.channel)));
                table.bind(s);
            } else {
                s.targets=collect(tile,new Scope((ServerLevel)tile.getLevel(),tier(tile)),s.channel);
            }
            s.version=s.channel.version;
        }
        return s.targets;
    }

    private static List<PipelineRouting.End> collect(TileEntityTransmitter tile,Scope scope,Channel channel) {
        var found=new ArrayList<PipelineRouting.End>();
        for (var other:channel.members) {
            if (other==tile || scope.level!=other.getLevel() && (scope.tier!=2 || tier(other)!=2)) continue;
            var out=PipeState.find(other);
            if (out==null || !out.output || out.channel!=channel) continue;
            for (var face:PipelineRouting.SIDES) {
                var id=PipelineRouting.outputId(other,face);
                if (id!=null) found.add(new PipelineRouting.End(other,face,id.toString(),out));
            }
        }
        for(var ep:channel.factories) {
            if (!ep.state.output || scope.level!=ep.host.getLevel() && (scope.tier!=2 || ep.tier()!=2)) continue;
            for(var port:ep.ports) if (!port.sends()) {
                int i=port.face();
                found.add(new PipelineRouting.End(null,PipelineRouting.SIDES[i],ep.state.ids[i].toString(),ep.state,ep));
            }
        }
        found.sort(Comparator.comparing(PipelineRouting.End::id));
        return List.copyOf(found);
    }

    static int peers(TileEntityTransmitter tile, PipeState s) {
        if (s.channel==null) return 0;
        int n=0;
        for (var t:s.channel.members) if (compatible(tile,t) && ticking(t)) n++;
        for(var ep:s.channel.factories) if(ep.reaches(tile,tier(tile)) && ep.online())n++;
        return n;
    }

    // One linear pass per channel, not an all-pairs scan. Local chains share heat, and
    // one singularity endpoint in each dimension forms a bridge to the other dimensions.
    static void exchangeHeat(TileEntityTransmitter tile, PipeState s) {
        Channel channel=s.channel;
        if (channel==null || channel.members.size()<2) return;
        long tick=tile.getLevel().getServer().getTickCount();
        if (tick%5!=0 || channel.heatTick==tick) return;
        channel.heatTick=tick;
        heatPairs(channel,Wireless::balance);
    }

    static void heatPairs(Channel channel,java.util.function.BiConsumer<ThermodynamicConductor,ThermodynamicConductor> pair) {
        var previous=new HashMap<ServerLevel,ThermodynamicConductor>();
        var bridges=new HashMap<ServerLevel,ThermodynamicConductor>();
        for (var member:channel.members) {
            if (!ticking(member) || !(member.getTransmitter() instanceof ThermodynamicConductor heat)
                  || heat.isRedstoneActivated()) continue;
            var state=PipeState.find(member);
            if (state==null || state.channel!=channel || state.tripped) continue;
            int limit=state.config.temp;
            if (limit>0 && (heat.buffer.getTemperature()>=limit)==state.config.hot) continue;
            var level=(ServerLevel)member.getLevel();
            var prev=previous.put(level,heat);
            if (prev!=null) pair.accept(prev,heat);
            if (tier(member)==2) bridges.putIfAbsent(level,heat);
        }
        ThermodynamicConductor last=null;
        for (var bridge:bridges.values()) {
            if (last!=null) pair.accept(last,bridge);
            last=bridge;
        }
    }

    private static void balance(ThermodynamicConductor a,ThermodynamicConductor b) {
        double delta=a.buffer.getTemperature()-b.buffer.getTemperature();
        double transfer=0.25*delta/(1/a.buffer.getHeatCapacity()+1/b.buffer.getHeatCapacity());
        if (!Double.isFinite(transfer) || Math.abs(transfer)<1e-6) return;
        a.buffer.setHeat(a.buffer.getHeat()-transfer);
        b.buffer.setHeat(b.buffer.getHeat()+transfer);
        int now=a.getLevel().getServer().getTickCount();
        var sender = PipeState.find(a.getTransmitterTile());
        sender.recordHeat(now,Math.abs(transfer));
        if (sender.channel != null) sender.channel.delivered(a.getLevel().getServer(), now);
        PipeState.find(b.getTransmitterTile()).recordHeat(now,Math.abs(transfer));
    }
}
