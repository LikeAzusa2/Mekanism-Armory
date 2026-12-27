package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.mixin.ItemTransitManagerAccessor;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongList;
import java.util.Map;
import java.util.UUID;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.content.network.transmitter.LogisticalTransporterBase;
import mekanism.common.content.transporter.PathfinderCache;
import mekanism.common.content.transporter.TransporterManager;
import mekanism.common.content.transporter.TransporterPathfinder;
import mekanism.common.content.transporter.TransporterStack;
import mekanism.common.lib.inventory.TransitRequest;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import mekanism.common.util.TransporterUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;

/** Restrict the two endpoints of a Mekanism shipment. Movement, network updates, inventory
 * prediction, transfer and rendering still run through the regular logistical transporter. */
public final class ItemTransit {
    private ItemTransit() {}

    public interface Carrier {
        @Nullable Route armory$route();
        void armory$route(Route route);
        void armory$path(Level level, LongList path);
    }

    public record Endpoint(BlockPos segment, Direction face, UUID id) {
        BlockPos inventory() {
            return segment.relative(face);
        }

        boolean valid(TileEntityTransmitter tile, boolean returning) {
            return tile != null && segment.equals(tile.getBlockPos()) && !tile.isRemoved()
                  && id.equals(returning ? PipelineRouting.inputId(tile, face) : PipelineRouting.outputId(tile, face));
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putLong("segment", segment.asLong());
            tag.putInt("face", face.get3DDataValue());
            tag.putUUID("id", id);
            return tag;
        }

        static Endpoint read(CompoundTag tag) {
            return new Endpoint(BlockPos.of(tag.getLong("segment")), Direction.from3DDataValue(tag.getInt("face")), tag.getUUID("id"));
        }
    }

    public static final class Route {
        final Endpoint origin;
        final Endpoint destination;
        boolean returning;
        long retryAt;

        Route(Endpoint origin, Endpoint destination) {
            this.origin = origin;
            this.destination = destination;
        }

        Endpoint endpoint() {
            return returning ? origin : destination;
        }

        public CompoundTag save() {
            var tag = new CompoundTag();
            tag.put("origin", origin.save());
            tag.put("destination", destination.save());
            tag.putBoolean("returning", returning);
            return tag;
        }

        public static Route read(CompoundTag tag) {
            var route = new Route(Endpoint.read(tag.getCompound("origin")), Endpoint.read(tag.getCompound("destination")));
            route.returning = tag.getBoolean("returning");
            return route;
        }
    }

    // Replenishment reserves stock per destination block. The selected face still governs
    // delivery, but two different faces may both insert into the same inventory.
    public static int incoming(TileEntityTransmitter to, Direction output, ItemStack stack) {
        if (stack.isEmpty() || to.getLevel() == null) return 0;
        var key = GlobalPos.of(to.getLevel().dimension(), to.getBlockPos().relative(output));
        var pending = ItemTransitManagerAccessor.armory$flowing().get(key);
        long amount = 0;
        if (pending != null) {
            for (var moving : pending) {
                if (ItemStack.isSameItemSameComponents(moving.itemStack, stack)) {
                    amount += moving.itemStack.getCount();
                }
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, amount);
    }

    public static int send(TileEntityTransmitter from, Direction input, TileEntityTransmitter to, Direction output,
          ItemStack stack, boolean simulate) {
        Level level = from.getLevel();
        if (level == null || level.isClientSide || level != to.getLevel() || stack.isEmpty()
              || !(from.getTransmitter() instanceof LogisticalTransporterBase start) || !start.isValid()
              || !(to.getTransmitter() instanceof LogisticalTransporterBase end) || !end.isValid()
              || !start.hasTransmitterNetwork() || start.getTransmitterNetwork() != end.getTransmitterNetwork()) return 0;
        UUID outId = PipelineRouting.outputId(to, output);
        UUID inId = PipelineRouting.inputId(from, input);
        // Draft inputs do not have a saved UUID yet. No route can be emitted with this placeholder.
        if (inId == null && simulate) inId = new UUID(0,0);
        if (outId == null || inId == null) return 0;
        var destination = new Endpoint(to.getBlockPos(), output, outId);
        var origin = new Endpoint(from.getBlockPos(), input, inId);
        if (destination.inventory().equals(origin.inventory())) return 0;
        var request = TransitRequest.simple(stack);
        return start.insertUnchecked(from, request, start.getColor(), !simulate, 1, (moving, req, ignored, pipe, min, emit) -> {
            moving.homeLocation = moving.originalLocation = origin.inventory().asLong();
            var handler = handler(end, destination, moving, stack);
            if (handler == null) return req.getEmptyResponse();
            var target = GlobalPos.of(level.dimension(), destination.inventory());
            var accepted = predict(target, output.getOpposite(), handler, req, stack);
            if (accepted.isEmpty()) return accepted;
            Carrier carrier = (Carrier) moving;
            carrier.armory$route(new Route(origin, destination));
            var path = path(start, destination, moving, accepted.getStack());
            if (path == null) return req.getEmptyResponse();
            if (emit) carrier.armory$path(level, path);
            return accepted;
        }).getSendingAmount();
    }

    // A simple chest or barrel has no per-face rules or side effects between slots. For
    // identical in-flight stacks, total free space minus all reservations is exact. Keep
    // Mek's full prediction for machines, mixed contents in transit and custom wrappers.
    private static TransitRequest.TransitResponse predict(GlobalPos target, Direction face, IItemHandler handler,
          TransitRequest request, ItemStack stack) {
        if (handler.getClass() == InvWrapper.class) {
            var container = ((InvWrapper)handler).getInv().getClass();
            if (container == BarrelBlockEntity.class || container == ChestBlockEntity.class) {
                var pending = ItemTransitManagerAccessor.armory$flowing().get(target);
                if (pending != null && pending.size()>=8) {
                    long reserved = 0;
                    for (var other : pending) {
                        if (other == null || !other.getPathType().hasTarget()) continue;
                        if (!ItemStack.isSameItemSameComponents(stack,other.itemStack)) {
                            return TransporterManager.getPredictedInsert(target,face,handler,request,Map.of());
                        }
                        reserved += other.itemStack.getCount();
                    }
                    int max = stack.getMaxStackSize();
                    ItemStack probe = stack.copyWithCount(max);
                    long free = -reserved;
                    for (int i=0, n=handler.getSlots(); i<n && free<stack.getCount(); i++) {
                        var current = handler.getStackInSlot(i);
                        if (!current.isEmpty() && (current.getCount()>=max || !ItemStack.isSameItemSameComponents(stack,current))) continue;
                        free += max-handler.insertItem(i,probe,true).getCount();
                    }
                    if (free<=0) return request.getEmptyResponse();
                    int count = (int)Math.min(stack.getCount(),free);
                    return request.createResponse(stack.copyWithCount(count),request.iterator().next());
                }
            }
        }
        return TransporterManager.getPredictedInsert(target,face,handler,request,Map.of());
    }

    /** Only this shipment may cross its explicitly managed end face. Never expose it to other stacks. */
    @Nullable
    public static IItemHandler delivery(LogisticalTransporterBase end, TransporterStack moving, Route route) {
        Endpoint target = route.endpoint();
        if (!target.valid(end.getTransmitterTile(), route.returning) || !moving.hasPath()
              || target.inventory().asLong() != moving.getDest() || moving.getSideOfDest() != target.face.getOpposite()) return null;
        return handler(end, target, moving, moving.itemStack);
    }

    @Nullable
    private static IItemHandler handler(LogisticalTransporterBase end, Endpoint target, TransporterStack moving, ItemStack stack) {
        Level level = end.getLevel();
        BlockPos inventory = target.inventory();
        if (!level.hasChunkAt(inventory) || end.getColor() != null && end.getColor() != moving.color) return null;
        var tile = level.getBlockEntity(inventory);
        if (tile instanceof TileEntityTransmitter || !TransporterUtils.canInsert(level, inventory, tile, moving.color, stack, target.face, false)) {
            return null;
        }
        return Capabilities.ITEM.getCapabilityIfLoaded(level, inventory, null, tile, target.face.getOpposite());
    }

    @Nullable
    private static LongList path(LogisticalTransporterBase start, Endpoint target, TransporterStack moving, ItemStack stack) {
        var network = start.getTransmitterNetwork();
        if (network == null || network.getTransmitter(target.segment) == null
              || start.getColor() != null && start.getColor() != moving.color) return null;
        var dest = target.inventory();
        var cached = PathfinderCache.getSingleCache(start, dest, target.face);
        if (cached != null && stillConnected(start, moving, cached.path())) return cached.path();
        // Target coordinates and the direction together uniquely identify the destination segment.
        var shared = GroupPaths.find(start,target,moving.color);
        if (shared != null && stillConnected(start,moving,shared)) return shared;
        var search = new TransporterPathfinder.Pathfinder(network, start.getLevel(), dest, start.getBlockPos(), moving, stack,
              (level, pos, tile, item, contents, side) -> side == target.face);
        if (!search.find(new Long2ObjectOpenHashMap<>()) || !search.hasPath()) return null;
        return PathfinderCache.addCachedPath(start, dest, search).path();
    }

    // In a loop the network UUID can stay the same after a diversion gate closes.
    // Check the cached edges as well as their colors before reserving inventory space.
    private static boolean stillConnected(LogisticalTransporterBase start, TransporterStack moving, LongList path) {
        var network = start.getTransmitterNetwork();
        var previous = start;
        for (int i = path.size() - 2; i > 0; i--) {
            long pos = path.getLong(i);
            var next = network.getTransmitter(pos);
            if (next == null || !next.isValid()
                  || !moving.canInsertToTransporter(next, moving.getSide(previous.getWorldPositionLong(), pos), previous)) {
                return false;
            }
            previous = next;
        }
        return true;
    }

    /** Return true only when the client needs a new route. A stranded stack stays in the native
     * transit map and NBT and will drop with the pipe, even while neither endpoint is loaded. */
    public static boolean reroute(LogisticalTransporterBase current, TransporterStack moving, Route route, long previous) {
        Level level = current.getLevel();
        long now = level.getGameTime();
        if (now < route.retryAt) return false;
        if (previous != Long.MAX_VALUE) moving.originalLocation = previous;
        for (int pass = route.returning ? 1 : 0; pass < 2; pass++) {
            boolean home = pass == 1;
            Endpoint target = home ? route.origin : route.destination;
            var end = current.getTransmitterNetwork().getTransmitter(target.segment);
            if (end != null && end.isValid() && target.valid(end.getTransmitterTile(), home)
                  && handler(end, target, moving, moving.itemStack) != null) {
                var path = path(current, target, moving, moving.itemStack);
                if (path != null) {
                    route.returning = home;
                    ((Carrier) moving).armory$path(level, path);
                    return true;
                }
            }
        }
        route.retryAt = now + 20;
        boolean changed = moving.hasPath() || !moving.initiatedPath;
        if (changed) {
            ((Carrier) moving).armory$path(level, LongList.of());
            moving.progress = 50;
        }
        return changed;
    }
}
