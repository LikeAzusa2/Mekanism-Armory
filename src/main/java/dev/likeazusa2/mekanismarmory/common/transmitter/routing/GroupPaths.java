package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import it.unimi.dsi.fastutil.doubles.DoubleHeapIndirectPriorityQueue;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import mekanism.api.text.EnumColor;
import mekanism.common.content.network.InventoryNetwork;
import mekanism.common.content.network.transmitter.LogisticalTransporterBase;
import net.minecraft.core.BlockPos;

/** Share reverse paths to managed outputs across senders. Server thread only.
 * The values retain neither the network nor any chunks, tiles or inventory handlers. */
public final class GroupPaths {
    private static final Map<InventoryNetwork,GroupPaths> GRAPHS = new WeakHashMap<>();
    private final Long2IntOpenHashMap index;
    private final long[] positions;
    private final int[] neighbors;
    private final EnumColor[] colors;
    private final double[] cost;
    private final boolean uniform;
    private final int capacity;
    private record Key(int end, EnumColor color) {}
    private final Map<Key,int[]> trees = new LinkedHashMap<>(16,0.75F,true);

    public static void invalidate(InventoryNetwork network) {
        GRAPHS.remove(network);
    }

    static LongList find(LogisticalTransporterBase from, ItemTransit.Endpoint target, EnumColor color) {
        var net = from.getTransmitterNetwork();
        int size = net.getTransmitters().size();
        if (size < 128 || size > 65536) return null;
        var graph = GRAPHS.computeIfAbsent(net, GroupPaths::new);
        return graph.path(from.getBlockPos(),target,color);
    }

    private GroupPaths(InventoryNetwork net) {
        int size = net.getTransmitters().size();
        capacity = Math.min(256,1_500_000 / size);
        index = new Long2IntOpenHashMap(size);
        index.defaultReturnValue(-1);
        neighbors = new int[size*6];
        Arrays.fill(neighbors,-1);
        positions = new long[size];
        colors = new EnumColor[size];
        cost = new double[size];
        boolean equal = true;
        int n = 0;
        for (var t : net.getTransmitters()) {
            positions[n] = t.getWorldPositionLong();
            index.put(positions[n],n);
            colors[n] = t.getColor();
            cost[n] = t.getCost();
            equal &= cost[n]==cost[0];
            n++;
        }
        uniform = equal;
        for (var t : net.getTransmitters()) {
            int i = index.get(t.getWorldPositionLong());
            if (!t.isValid()) continue;
            for (var side : PipelineRouting.SIDES) {
                long pos = BlockPos.offset(positions[i],side);
                int j = index.get(pos);
                if (j<0) continue;
                var next = net.getTransmitter(pos);
                if (next!=null && next.isValid() && t.canConnectMutual(side,next)) neighbors[6*i+side.ordinal()]=j;
            }
        }
    }

    private LongList path(BlockPos from, ItemTransit.Endpoint target, EnumColor color) {
        int start = index.get(from.asLong()), end = index.get(target.segment().asLong());
        if (start<0 || end<0) return null;
        Key key = new Key(end,color);
        int[] next = trees.get(key);
        if (next==null) {
            next = compute(key);
            if (trees.size()>=capacity) trees.remove(trees.keySet().iterator().next());
            trees.put(key,next);
        }
        if (next[start]<0) return null;
        // Preserve Mek's search radius. Leave unusual detours to its normal pathfinder.
        double maxSq = Math.max(16,4*from.distSqr(target.inventory()));
        var path = new LongArrayList(64);
        for (int i=start;;i=next[i]) {
            long p = positions[i];
            double dx=BlockPos.getX(p)-from.getX(), dy=BlockPos.getY(p)-from.getY(), dz=BlockPos.getZ(p)-from.getZ();
            if (dx*dx+dy*dy+dz*dz>maxSq) return null;
            path.add(p);
            if (i==end) break;
        }
        path.add(target.inventory().asLong());
        for (int i=0,j=path.size()-1;i<j;i++,j--) path.set(j,path.set(i,path.getLong(j)));
        return path;
    }

    private int[] compute(Key key) {
        int n = positions.length;
        int[] next = new int[n];
        Arrays.fill(next,-1);
        next[key.end] = key.end;
        if (uniform) {
            int[] queue = new int[n];
            queue[0] = key.end;
            int tail = 1;
            for (int head=0;head<tail;head++) {
                int node=queue[head];
                for (int j=node*6;j<node*6+6;j++) {
                    int i=neighbors[j];
                    if (i<0 || next[i]>=0 || colors[i]!=null && colors[i]!=key.color) continue;
                    next[i]=node;
                    queue[tail++]=i;
                }
            }
        } else {
            // Reverse Dijkstra. Forward movement charges the segment being entered.
            double[] distance = new double[n];
            Arrays.fill(distance,Double.POSITIVE_INFINITY);
            distance[key.end]=0;
            var queue = new DoubleHeapIndirectPriorityQueue(distance);
            queue.enqueue(key.end);
            while (!queue.isEmpty()) {
                int node=queue.dequeue();
                double candidate=distance[node]+cost[node];
                for (int j=node*6;j<node*6+6;j++) {
                    int i=neighbors[j];
                    if (i<0 || candidate>=distance[i] || colors[i]!=null && colors[i]!=key.color) continue;
                    distance[i]=candidate;
                    next[i]=node;
                    if (queue.contains(i)) queue.changed(i);
                    else queue.enqueue(i);
                }
            }
        }
        return next;
    }
}
