package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.UUID;
import net.minecraft.world.level.block.entity.BlockEntity;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;

/** Read-only view of the selected segment's configured paths. Never probe inventories or advance routing. */
public final class WirelessLinks {
    public static final int LIMIT=32, RANGE=96;
    private record Edge(long pos,int flow,double distance) {}
    private final PriorityQueue<Edge> nearest=new PriorityQueue<>(LIMIT,Comparator.comparingDouble(Edge::distance).reversed());
    private int distant,remote,extra;

    public static CompoundTag snapshot(ServerLevel level,BlockPos pos,UUID owner,String kind,String frequency) {
        var result=new CompoundTag();
        var chunk=level.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
        if (chunk==null)return result;
        var entity=chunk.getBlockEntity(pos,LevelChunk.EntityCreationType.CHECK);
        if(entity instanceof TileEntityConfigurableMachine f && FactoryControl.get(f)!=null) {
            var ep=FactoryControl.get(f).radio.find(owner,kind,frequency);
            if(ep==null || !ep.online())return result;
            var links=new WirelessLinks();
            for(var peer:ep.state.channel.members) {
                var other=PipeState.find(peer);
                if(other!=null && other.channel==ep.state.channel && Wireless.ticking(peer)
                      && !peer.getTransmitter().isRedstoneActivated() && ep.reaches(peer,Wireless.tier(peer)))
                    links.route(f,ep.state,peer,other);
            }
            for(var peer:ep.state.channel.factories)
                if(peer.online() && ep.reaches(peer.host,peer.tier())) links.route(f,ep.state,peer.host,peer.state);
            links.write(result);
            return result;
        }
        if(!(entity instanceof TileEntityTransmitter tile))return result;
        var state=PipeState.find(tile);
        if (state==null || state.channel==null || !owner.equals(state.owner) || !state.config.frequency.equals(frequency)
              || !Wireless.ticking(tile) || !PipelineRouting.kind(tile).id.equals(kind)) return result;
        var view=new WirelessLinks();
        if (PipelineRouting.kind(tile)==Kind.THERMODYNAMIC_CONDUCTOR) {
            Wireless.heatPairs(state.channel,(a,b) -> {
                if (a.getTransmitterTile()==tile) view.add(tile,b.getTransmitterTile(),3);
                if (b.getTransmitterTile()==tile) view.add(tile,a.getTransmitterTile(),3);
            });
        } else {
            if (!tile.getTransmitter().isRedstoneActivated()) for (var ep:state.channel.factories)
                if(ep.online() && ep.reaches(tile,Wireless.tier(tile))) view.route(tile,state,ep.host,ep.state);
            for (var peer:state.channel.members) {
                var other=PipeState.find(peer);
                if (other==null || !Wireless.linked(tile,peer,other)) continue;
                int flow=(routes(state,other)?1:0) | (routes(other,state)?2:0);
                if (flow!=0) view.add(tile,peer,flow);
            }
        }
        view.write(result);
        return result;
    }

    private static boolean routes(PipeState from,PipeState to) {
        if (!to.output) return false;
        int inputs=0;
        for (int i=0;i<6;i++) {
            int mode=from.config.ports[i].mode;
            if (mode==1 || mode==2) inputs|=1<<i;
        }
        if (inputs==0) return false;
        if (from.config.rules.isEmpty()) return true;
        for (int i=0;i<6;i++) {
            var port=to.config.ports[i];
            if (port.mode!=3) continue;
            String id=to.ids[i].toString();
            for (var rule:from.config.rules) {
                if ((rule.faces & inputs)==0) continue;
                if (RouteEngine.selects(rule.overflow,id,port.group)) return true;
                for (String key:rule.targets) if (RouteEngine.selects(key,id,port.group)) return true;
            }
        }
        return false;
    }

    private void route(BlockEntity tile,PipeState state,BlockEntity peer,PipeState other) {
        int flow=(routes(state,other)?1:0) | (routes(other,state)?2:0);
        if(flow!=0)add(tile,peer,flow);
    }

    private void add(BlockEntity tile,BlockEntity peer,int flow) {
        if (tile.getLevel()!=peer.getLevel()) {remote++;return;}
        var pos=peer.getBlockPos();
        double distance=tile.getBlockPos().distSqr(pos);
        if (distance>RANGE*RANGE) {distant++;return;}
        if (nearest.size()==LIMIT) {
            extra++;
            if (nearest.peek().distance<=distance) return;
            nearest.remove();
        }
        nearest.add(new Edge(pos.asLong(),flow,distance));
    }

    private void write(CompoundTag result) {
        var links=new ListTag();
        for (var edge:nearest) {
            var tag=new CompoundTag();
            tag.putLong("pos",edge.pos);
            tag.putByte("flow",(byte)edge.flow);
            links.add(tag);
        }
        result.put("links",links);
        result.putInt("remote",remote);
        result.putInt("distant",distant);
        result.putInt("extra",extra);
    }
}
