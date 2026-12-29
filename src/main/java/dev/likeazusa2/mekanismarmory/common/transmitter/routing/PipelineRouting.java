package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import java.util.*;
import mekanism.api.IConfigCardAccess;
import mekanism.common.content.network.transmitter.ThermodynamicConductor;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

public final class PipelineRouting {
    static final Direction[] SIDES = Direction.values();
    private static final Map<Level,Index> INDEX = new WeakHashMap<>();

    private PipelineRouting() {}

    private static final class Index {
        final Map<Kind,Set<BlockPos>> outputs = new EnumMap<>(Kind.class);
        long version;
    }

    record End(TileEntityTransmitter tile, Direction side, String id, PipeState state, FactoryRadio.Endpoint factory) {
        End(TileEntityTransmitter tile,Direction side,String id,PipeState state) {this(tile,side,id,state,null);}
        net.minecraft.world.level.block.entity.BlockEntity host() {return factory==null?tile:factory.host;}
        BlockPos destination() {return factory==null?tile.getBlockPos().relative(side):factory.host.getBlockPos();}
        Object handler(Kind kind) {return factory==null?PipeIO.handler(tile,side,kind):factory.handler(side.ordinal());}
        boolean valid(FactoryRadio.Endpoint source) {
            return source.state.channel==state.channel && state.channel!=null && port().mode==3 &&
                  (factory!=null ? factory.online() && source.reaches(factory.host,factory.tier()) :
                  Wireless.ticking(tile) && PipeState.find(tile)==state && !tile.getTransmitter().isRedstoneActivated()
                  && source.reaches(tile,Wireless.tier(tile)));
        }
        PipeConfig.Port port() { return state.config.ports[side.ordinal()]; }
        boolean valid(TileEntityTransmitter source) {
            if (factory!=null) {
                var in=PipeState.find(source);
                return in!=null && in.channel==state.channel && factory.online() && factory.reaches(source,Wireless.tier(source))
                      && Wireless.ticking(source) && !source.getTransmitter().isRedstoneActivated();
            }
            if (state.config.wireless) return state.config.enabled && port().mode==3 && Wireless.linked(source,tile,state);
            var net = source.getTransmitter().getTransmitterNetwork();
            return !tile.isRemoved() && tile.isLoaded() && state.config.enabled && port().mode == 3
                  && (tile == source || net != null && net == tile.getTransmitter().getTransmitterNetwork());
        }
    }

    public static boolean alarm(TileEntityTransmitter tile) {
        var s = PipeState.find(tile);
        return s != null && s.config.enabled && s.tripped;
    }

    public static Kind kind(TileEntityTransmitter tile) {
        return ArmoryPipelines.kind(tile);
    }

    public static UUID outputId(TileEntityTransmitter tile, Direction face) {
        var state = PipeState.find(tile);
        int i = face.ordinal();
        return state != null && state.config.enabled && state.config.ports[i].mode == 3 ? state.ids[i] : null;
    }

    public static UUID inputId(TileEntityTransmitter tile, Direction face) {
        var state = PipeState.find(tile);
        int i = face.ordinal();
        if (state == null || !state.config.enabled) return null;
        int mode = state.config.ports[i].mode;
        return mode == 1 || mode == 2 ? state.ids[i] : null;
    }

    private static void join(TileEntityTransmitter tile, PipeState state) {
        var index = INDEX.computeIfAbsent(tile.getLevel(), l -> new Index());
        state.joined = true;
        if (state.config.wireless) WirelessDirectory.remember(tile,state);
        state.version = -1;
        // Spread the first weighted extraction over one normal pull interval. Subsequent
        // pulls keep the configured cadence, even if many senders were loaded together.
        if (state.config.enabled && kind(tile)==Kind.LOGISTICAL_TRANSPORTER
              && state.config.rules.stream().anyMatch(r -> r.strategy==2)) {
            long now = tile.getLevel().getGameTime();
            int interval = ArmoryPipelines.tier(tile).interval.get();
            for (int i=0;i<SIDES.length;i++) {
                if (state.config.ports[i].mode==1 && state.config.ports[i].redstone==0)
                    state.retry[i] = Math.max(state.retry[i],now+1+Math.floorMod(net.minecraft.util.Mth.getSeed(tile.getBlockPos())+i,interval));
            }
        }
        state.watchPower = Arrays.stream(state.config.ports).anyMatch(p -> p.redstone != 0);
        state.output = state.config.enabled && Arrays.stream(state.config.ports).anyMatch(p -> p.mode == 3);
        if (state.config.wireless) {
            if (state.config.enabled) Wireless.join(tile,state);
        } else if (state.output) {
            state.outputNetwork = tile.getTransmitter().getTransmitterNetwork();
            index.outputs.computeIfAbsent(kind(tile), k -> new HashSet<>()).add(tile.getBlockPos());
            index.version++;
        }
    }

    public static void separate(TileEntityTransmitter tile, boolean present) {
        var state=PipeState.find(tile);
        if (!present && state!=null && state.config.wireless && tile.getLevel() instanceof net.minecraft.server.level.ServerLevel level) {
            var pos=tile.getBlockPos();
            var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            // setRemoved also runs when a chunk is discarded. Only forget an actual replacement.
            if (chunk!=null && chunk.getBlockState(pos).getBlock()!=tile.getBlockState().getBlock())
                WirelessDirectory.forget(tile);
        }
        leave(tile);
    }

    public static void leave(TileEntityTransmitter tile) {
        PipeState state = PipeState.find(tile);
        if (state == null || !state.joined) return;
        state.joined = false;
        Wireless.leave(tile,state);
        state.selections.clear();
        state.targets = List.of();
        state.lastNetwork = null;
        state.outputNetwork = null;
        var index = INDEX.get(tile.getLevel());
        if (index != null && index.outputs.getOrDefault(kind(tile), Collections.emptySet()).remove(tile.getBlockPos())) index.version++;
    }

    static List<End> targets(TileEntityTransmitter tile, PipeState state) {
        if (state.config.wireless) return Wireless.targets(tile,state);
        var index = INDEX.computeIfAbsent(tile.getLevel(), l -> new Index());
        var net = tile.getTransmitter().getTransmitterNetwork();
        if (state.version != index.version || net != state.lastNetwork) {
            var found = new ArrayList<End>();
            var level = tile.getLevel();
            for (var pos : index.outputs.getOrDefault(kind(tile),Set.of())) {
                if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof TileEntityTransmitter other)) continue;
                var os = PipeState.find(other);
                if (os == null || !os.config.enabled || os.config.wireless) continue;
                if (tile != other && (net == null || net != other.getTransmitter().getTransmitterNetwork())) continue;
                for (var side : SIDES) {
                    UUID id = outputId(other,side);
                    if (id != null) found.add(new End(other,side,id.toString(),os));
                }
            }
            found.sort(Comparator.comparing(End::id));
            state.version = index.version;
            state.lastNetwork = net;
            state.selections.clear();
            state.targets = List.copyOf(found);
        }
        return state.targets;
    }

    public static boolean apply(TileEntityTransmitter tile, PipeConfig settings) {
        return apply(tile,settings,null);
    }

    public static boolean apply(TileEntityTransmitter tile, PipeConfig settings, UUID actor) {
        return apply(tile,settings,actor,null);
    }

    // A pasted layout can reference an output before its segment has been committed.
    static boolean apply(TileEntityTransmitter tile, PipeConfig settings, UUID actor, UUID[] reserved) {
        if (!Wireless.canEdit(tile,actor)) return false;
        if (kind(tile) == null || tile.isRemoved() || tile.getLevel() == null || tile.getLevel().isClientSide) return false;
        PipeState state = PipeState.find(tile);
        if (state == null) {
            state = new PipeState();
            if (reserved != null) for(int i=0;i<6;i++)if(reserved[i]!=null)state.ids[i]=reserved[i];
        } else if(reserved!=null) {
            for(int i=0;i<6;i++)if(reserved[i]!=null && !state.ids[i].equals(reserved[i]))return false;
        }
        if (state.busy || !state.pending.isEmpty() && !settings.enabled) return false;
        var next = PipeConfig.read(settings.write());
        if (next.wireless && (actor==null || next.frequency.isBlank() || Wireless.tier(tile)==0)) return false;
        if (!state.pending.isEmpty() && (next.wireless!=state.config.wireless
              || next.wireless && !next.frequency.equals(state.config.frequency))) return false;
        for (var batch : state.pending) {
            int i = batch.face().ordinal();
            if (next.ports[i].mode != state.config.ports[i].mode) return false;
            if (next.wireless && next.rules.isEmpty()) continue;
            int index = RouteEngine.match(tile,next,batch);
            if (index < 0 || next.rules.get(index).targets.isEmpty() && next.rules.get(index).overflow.isEmpty()) return false;
        }
        if (kind(tile) == Kind.THERMODYNAMIC_CONDUCTOR) {
            for (var port : next.ports) if (port.mode > 0 && port.mode < 4) return false;
        }
        for (var rule : next.rules) {
            if (rule.strategy == 3 && (rule.min > rule.max || rule.max == 0)) return false;
            if (rule.exact.sizeInBytes() > 8192 || !rule.exact.isEmpty()
                  && !rule.exact.getString("id").equals(rule.filter)) return false;
        }
        leave(tile);
        var tx = tile.getTransmitter();
        for (Direction face : SIDES) {
            int i = face.ordinal();
            if (!state.config.enabled || state.config.ports[i].mode == 0 && !state.tripped)
                state.original[i] = tx.getConnectionTypeRaw(face);
        }
        if (state.config.wireless && !next.wireless) WirelessDirectory.forget(tile);
        state.config = next;
        state.owner = next.wireless ? actor : null;
        state.resetRuntime();
        state.tripped = false;
        PipeState.attach(tile,state);
        join(tile,state);
        refresh(tile,state);
        tile.setChanged();
        return true;
    }

    private static void refresh(TileEntityTransmitter tile, PipeState state) {
        var tx = tile.getTransmitter();
        var level = tile.getLevel();
        for (var side : SIDES) {
            int i = side.ordinal();
            int mode = state.config.enabled ? state.config.ports[i].mode : 0;
            ConnectionType connection = state.original[i];
            if (mode == 4 && level.hasChunkAt(tile.getBlockPos().relative(side))
                  && level.getBlockEntity(tile.getBlockPos().relative(side)) instanceof TileEntityTransmitter)
                connection = ConnectionType.NORMAL;
            else if (mode != 0) connection = ConnectionType.NONE;
            if (state.tripped) connection = ConnectionType.NONE;
            if (tx.getConnectionTypeRaw(side) != connection) {
                tx.setConnectionTypeRaw(side,connection);
                tx.onModeChange(side);
            }
        }
        tile.invalidateCapabilities();
        tx.refreshConnections();
        tile.sendUpdatePacket();
        level.updateNeighborsAt(tile.getBlockPos(),tile.getBlockState().getBlock());
    }

    public static void tick(Level level, BlockPos pos, BlockState block, TileEntityTransmitter tile) {
        TileEntityTransmitter.tickServer(level,pos,block,tile);
        var state = PipeState.find(tile);
        if (state == null || !tile.isLoaded() || tile.isRemoved()) return;
        if (!state.joined && (state.config.enabled || state.config.wireless)) join(tile,state);
        if (!state.config.enabled) return;
        if (!state.config.wireless && state.output && state.outputNetwork != tile.getTransmitter().getTransmitterNetwork()) {
            state.outputNetwork = tile.getTransmitter().getTransmitterNetwork();
            INDEX.get(level).version++;
        }
        if (state.version >= 0 && state.version != (state.channel!=null ? state.channel.version : INDEX.get(level).version)) {
            state.selections.clear();
            state.targets = List.of();
            state.lastNetwork = null;
            state.version = -1;
        }
        if (tile.getTransmitter() instanceof ThermodynamicConductor heat) {
            int limit = state.config.temp;
            double current = heat.buffer.getTemperature();
            boolean alarm = limit > 0 && (state.config.hot ? current >= limit : current < limit);
            if (alarm != state.tripped) {
                state.tripped = alarm;
                state.status = alarm ? "alarm" : "idle";
                refresh(tile,state);
                tile.setChanged();
            }
            if (state.channel!=null) Wireless.exchangeHeat(tile,state);
            return;
        }
        RouteEngine.tick(tile,state);
    }

    public static void changed(TileEntityTransmitter tile, Direction face) {
        var state = PipeState.find(tile);
        if (state == null || !state.config.enabled || face == null || tile.getLevel() == null || tile.getLevel().isClientSide) return;
        int i = face.ordinal();
        state.retry[i] = 0;
        if (state.channel!=null && state.config.ports[i].mode==3) state.channel.neighborVersion++;
        if (state.config.ports[i].mode == 4 && !state.tripped) {
            var pos = tile.getBlockPos().relative(face);
            var type = tile.getLevel().hasChunkAt(pos) && tile.getLevel().getBlockEntity(pos) instanceof TileEntityTransmitter
                  ? ConnectionType.NORMAL : ConnectionType.NONE;
            var tx = tile.getTransmitter();
            if (tx.getConnectionTypeRaw(face) != type) {
                tx.setConnectionTypeRaw(face,type);
                tx.onModeChange(face);
                tile.setForceUpdate();
            }
        }
    }

    // Keep automation off the vanilla ejector list while exposing the familiar pull/push arms to the client.
    public static void display(TileEntityTransmitter tile, PipeState state, CompoundTag tag) {
        if (!state.config.enabled || state.tripped || tile.getLevel() == null) return;
        int[] raw = tag.getIntArray("connection");
        if (raw.length != 6) return;
        int mask = tag.getByte("acceptors");
        for (int i=0;i<6;i++) {
            int mode = state.config.ports[i].mode;
            if (mode < 1 || mode > 3) continue;
            var pos = tile.getBlockPos().relative(SIDES[i]);
            if (!tile.getLevel().hasChunkAt(pos) || tile.getLevel().isEmptyBlock(pos)) continue;
            raw[i] = (mode == 1 ? ConnectionType.PULL : mode == 3 ? ConnectionType.PUSH : ConnectionType.NORMAL).ordinal();
            mask |= 1 << i;
        }
        tag.putIntArray("connection",raw);
        tag.putByte("acceptors",(byte)mask);
    }

    public static IConfigCardAccess card(TileEntityTransmitter tile, Direction face) {
        return new IConfigCardAccess() {
            public Block getConfigurationDataType() {
                return kind(tile).block(dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier.RADIANT);
            }
            public CompoundTag getConfigurationData(HolderLookup.Provider lookup, Player player) {
                var tag = new CompoundTag();
                if (!Wireless.canEdit(tile,player.getUUID())) return tag;
                var copy = PipelineTuner.config(tile).write();
                copy.remove("frequency");
                copy.remove("wireless");
                tag.put("routing",copy);
                return tag;
            }
            public void setConfigurationData(HolderLookup.Provider lookup, Player player, CompoundTag data) {
                if (!player.mayBuild() || !data.contains("routing")) return;
                try {
                    var copy=PipeConfig.read(data.getCompound("routing"));
                    var current=PipelineTuner.config(tile);
                    copy.wireless=current.wireless;
                    copy.frequency=current.frequency;
                    if(current.wireless)copy.enabled=current.enabled;
                    if (apply(tile,copy,player.getUUID())) return;
                } catch (IllegalArgumentException ignored) {}
                player.displayClientMessage(Component.translatable("pipe.mekanismarmory.invalid"), false);
            }
            public void configurationDataSet() {}
        };
    }
}
