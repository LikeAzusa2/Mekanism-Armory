package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import java.util.*;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.world.level.Level;

/** Lives on the actual transmitter. No state allocation on native or untouched Armory pipes. */
public final class PipeState {
    public interface Access {
        PipeState armory$routing();
        void armory$routing(PipeState state);
    }

    public static PipeState find(TileEntityTransmitter tile) {
        return ((Access)tile).armory$routing();
    }

    public PipeConfig config = new PipeConfig();
    final UUID[] ids = new UUID[6];
    final ConnectionType[] original = new ConnectionType[6];
    final List<Shipment> pending = new ArrayList<>();
    UUID owner;
    Wireless.Channel channel;
    int revision;
    final int[] cursors = new int[16];
    final Map<PipeConfig.Rule,RouteEngine.Selection> selections = new IdentityHashMap<>();
    final Set<String> filling = new HashSet<>();
    boolean tripped, joined, busy;
    boolean[] powered = new boolean[6], pulse = new boolean[6];
    long[] used = new long[6], retry = new long[6];
    int[] backoff = new int[6], nextSlot = new int[6];
    long budgetTick = Long.MIN_VALUE, lastSample, rate, total, retryPending;
    int pendingTurn;
    String status = "idle", lastResource = "", lastTarget = "";
    Direction lastFace;
    Object lastNetwork, outputNetwork;
    boolean output, watchPower, scanning;
    Map<net.neoforged.neoforge.items.IItemHandler,PipeIO.InventoryScan> scans;
    long version = -1;
    List<PipelineRouting.End> targets = List.of();

    public PipeState() {
        Arrays.setAll(ids, i -> UUID.randomUUID());
        Arrays.fill(original, ConnectionType.NORMAL);
    }

    public static void attach(TileEntityTransmitter tile, PipeState state) {
        ((Access)tile).armory$routing(state);
    }

    void resetRuntime() {
        Arrays.fill(cursors, 0);
        Arrays.fill(retry, 0);
        Arrays.fill(backoff, 0);
        Arrays.fill(pulse, false);
        filling.clear();
        status = "idle";
        lastResource = lastTarget = "";
        lastFace = null;
        version = -1;
        retryPending = 0;
        rate=total=0;
        lastSample=0;
        heatPeriod=-1;
        heatCurrent=heatPrevious=0;
        revision++;
    }

    public CompoundTag save(HolderLookup.Provider lookup) {
        var tag = config.write();
        if (owner!=null) tag.putUUID("wirelessOwner",owner);
        for (int i=0; i<6; i++) {
            tag.putUUID("id"+i, ids[i]);
            tag.putInt("old"+i,original[i].ordinal());
        }
        tag.putIntArray("cursors", cursors);
        tag.putInt("revision",revision);
        var active = new ListTag();
        filling.forEach(key -> active.add(StringTag.valueOf(key)));
        tag.put("refill", active);
        var queue = new ListTag();
        for (var shipment : pending) queue.add(shipment.save(lookup));
        tag.put("queue",queue);
        tag.putBoolean("cut", tripped);
        return tag;
    }

    public static PipeState load(HolderLookup.Provider lookup, CompoundTag tag) {
        var s = new PipeState();
        s.config = PipeConfig.read(tag);
        if (tag.hasUUID("wirelessOwner")) s.owner=tag.getUUID("wirelessOwner");
        for (int i=0;i<6;i++) {
            s.ids[i] = tag.getUUID("id"+i);
            s.original[i] = ConnectionType.values()[tag.getInt("old"+i)];
        }
        int[] cursors = tag.getIntArray("cursors");
        System.arraycopy(cursors,0,s.cursors,0,Math.min(16,cursors.length));
        s.revision = tag.getInt("revision");
        for (Tag key : tag.getList("refill", Tag.TAG_STRING)) s.filling.add(key.getAsString());
        for (Tag entry : tag.getList("queue",Tag.TAG_COMPOUND)) s.pending.add(Shipment.load(lookup,(CompoundTag)entry));
        s.tripped = tag.getBoolean("cut");
        return s;
    }

    // Wireless heat is measured as total heat exchanged, not the conductor temperature.
    private int heatPeriod=-1;
    private double heatCurrent, heatPrevious;

    void recordHeat(int tick,double amount) {
        int period=tick/20;
        if (period!=heatPeriod) {
            heatPrevious=period==heatPeriod+1 ? heatCurrent : 0;
            heatCurrent=0;
            heatPeriod=period;
        }
        heatCurrent+=amount;
    }

    double heatRate(int tick) {
        int period=tick/20;
        return period==heatPeriod ? heatPrevious : period==heatPeriod+1 ? heatCurrent : 0;
    }

    // Both sides of a wireless transfer use the same server clock, even when
    // different dimensions tick on opposite sides of a sampling boundary.
    void countWireless(int tick,long amount) {
        int period=tick/20;
        if (lastSample!=period) {
            rate=period==lastSample+1 ? total : 0;
            lastSample=period;
            total=0;
        }
        total+=Math.min(Long.MAX_VALUE-total,amount);
    }

    public long throughput(int tick) {
        if (!config.wireless) return rate;
        int period=tick/20;
        return period==lastSample ? rate : period==lastSample+1 ? total : 0;
    }

    void budget(Level level, TileEntityTransmitter tile) {
        long now = level.getGameTime();
        if (budgetTick == now) return;
        budgetTick = now;
        Arrays.fill(used, 0);
        boolean on = watchPower && level.hasNeighborSignal(tile.getBlockPos());
        if (watchPower) for (Direction side : PipelineRouting.SIDES) {
            int i = side.ordinal();
            if (config.ports[i].redstone != 0) {
                if (on && !powered[i]) pulse[i] = true;
                powered[i] = on;
            }
        }
        if (!config.wireless && now-lastSample >= 20) {
            rate = total;
            lastSample = now;
            total = 0;
        }
    }

    boolean allowed(int i) {
        return switch (config.ports[i].redstone) {
            case 1 -> powered[i];
            case 2 -> !powered[i];
            case 3 -> pulse[i];
            default -> true;
        };
    }

    void count(int i, long n, boolean measure) {
        used[i] += n;
        pulse[i] = false;
        if (measure) total += Math.min(Long.MAX_VALUE - total, n);
    }
}
