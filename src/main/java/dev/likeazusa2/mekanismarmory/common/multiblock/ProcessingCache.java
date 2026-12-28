package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Tower;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Cell;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.Rotor;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import mekanism.api.chemical.BasicChemicalTank;
import mekanism.common.capabilities.energy.BasicEnergyContainer;
import mekanism.common.capabilities.fluid.BasicFluidTank;
import mekanism.common.lib.multiblock.MultiblockCache;
import mekanism.common.lib.multiblock.MultiblockData;
import mekanism.common.lib.multiblock.MultiblockManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

/** Mek owns persistence. Passive casings have no ticking block entities, so their
 * inventory references are stored together with the cache, partitioned by dimension. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class ProcessingCache extends MultiblockCache<MultiblockData> {
    public enum Family {
        CELL(1, 2, Cell.INPUT, Cell.CAPACITY, Cell.POWER),
        TOWER(1 + Tower.SLOTS, Tower.SLOTS, Tower.INPUT, Tower.CAPACITY, Tower.POWER),
        ROTOR(1, 1, Rotor.CAPACITY, Rotor.CAPACITY, Rotor.POWER);

        public final MultiblockManager<MultiblockData> manager;
        final int fluids, gases, input, capacity, power;
        private final Set<UUID> retired = new HashSet<>();
        private final Map<String, Long2ObjectOpenHashMap<UUID>> members = new HashMap<>();

        Family(int fluids, int gases, int input, int capacity, int power) {
            this.input = input;
            this.capacity = capacity;
            this.power = power;
            this.fluids = fluids;
            this.gases = gases;
            manager = new MultiblockManager<>("armory_processing_" + name().toLowerCase(java.util.Locale.ROOT),
                  () -> new ProcessingCache(this), () -> {
                      // Shape discovery is performed by CellShape, TowerShape and RotorShape.
                      throw new UnsupportedOperationException("Processing structures use their own shape validators");
                  });
        }
    }

    private final Family family;
    private final LongOpenHashSet positions = new LongOpenHashSet();
    private String dimension;
    private UUID id;
    private CompoundTag settings = new CompoundTag();
    private ProcessingController live;
    private boolean pending;

    private ProcessingCache(Family family) {
        this.family = family;
    }

    public static void register() {
        // Construct all managers before Mekanism loads its SavedData, even on a cold start.
        Family.values();
    }

    @SubscribeEvent public static void stopped(ServerStoppedEvent event) {
        for (Family family : Family.values()) {
            family.members.clear();
            family.retired.clear();
        }
    }

    private Long2ObjectOpenHashMap<UUID> index() {
        return family.members.computeIfAbsent(dimension, key -> new Long2ObjectOpenHashMap<>());
    }

    static void removed(Level level, BlockPos pos) {
        String dim = level.dimension().location().toString();
        for (Family family : Family.values()) {
            var map = family.members.get(dim);
            if (map == null) continue;
            UUID id = map.remove(pos.asLong());
            if (id != null && family.manager.getCache(id) instanceof ProcessingCache cache) {
                cache.positions.remove(pos.asLong());
                if (cache.live != null && cache.live.getBlockPos().equals(pos)) cache.release(cache.live);
                if (cache.positions.isEmpty()) family.retired.add(id);
                cache.changed();
            }
        }
    }

    private static ProcessingCache fresh(Family family, String dimension) {
        var cache = (ProcessingCache) family.manager.createCache();
        cache.dimension = dimension;
        cache.id = family.manager.getUniqueInventoryID();
        cache.getEnergyContainers(null).add(BasicEnergyContainer.create(family.power, null));
        for (int i = 0; i < family.fluids; i++) {
            cache.getFluidTanks(null).add(BasicFluidTank.create(i == 0 ? family.input : family.capacity, null));
        }
        for (int i = 0; i < family.gases; i++) cache.getChemicalTanks(null).add(BasicChemicalTank.create(family.capacity, null));
        return cache;
    }

    private void unindex() {
        var index = index();
        var old = positions.iterator();
        while (old.hasNext()) index.remove(old.nextLong(), id);
        positions.clear();
    }

    // Merge into a scratch cache first. Incompatible routes or overflow leave every original intact.
    private static ProcessingCache combine(Family family, String dimension, Set<ProcessingCache> sources) {
        var result = fresh(family, dimension);
        var rejected = new RejectContents();
        long energy = 0;
        CompoundTag common = null;
        for (var source : sources) {
            source.capture();
            if (common != null && !common.equals(source.settings)) return null;
            common = source.settings;
            energy += source.getEnergyContainers(null).getFirst().getEnergy();
            if (energy > family.power) return null;
            result.merge(source, rejected);
            if (!rejected.rejectedFluids.isEmpty() || !rejected.rejectedChemicals.isEmpty()) return null;
        }
        result.settings = common.copy();
        return result;
    }

    static ProcessingCache bind(ProcessingController tile, BlockPos min, BlockPos max) {
        Family family = tile.family;
        Level level = tile.getLevel();
        String dim = level.dimension().location().toString();
        var map = family.members.get(dim);
        var members = new LongOpenHashSet();
        var sources = new LinkedHashSet<ProcessingCache>();
        for (var pos : BlockPos.betweenClosed(min, max)) {
            if (!(level.getBlockState(pos).getBlock() instanceof ProcessingCasing)) continue;
            long key = pos.asLong();
            members.add(key);
            UUID id = map == null ? null : map.get(key);
            if (id != null && family.manager.getCache(id) instanceof ProcessingCache found) {
                if (found.live != null && found.live != tile) return null;
                sources.add(found);
            }
        }
        ProcessingCache cache = switch (sources.size()) {
            case 0 -> fresh(family, dim);
            case 1 -> sources.getFirst();
            default -> combine(family, dim, sources);
        };
        if (cache == null) return null;
        if (!sources.isEmpty() && cache.live != tile) {
            tile.restore(cache, cache.settings.copy(), level.registryAccess());
        }
        if (sources.size() > 1) {
            for (var source : sources) {
                source.live = null;
                source.unindex();
                family.retired.add(source.id);
            }
        }
        if (!cache.positions.equals(members)) {
            cache.unindex();
            var index = cache.index();
            cache.positions.addAll(members);
            var it = members.iterator();
            while (it.hasNext()) index.put(it.nextLong(), cache.id);
        }
        if (!family.retired.isEmpty()) {
            family.manager.replaceCaches(family.retired, cache.id, cache);
            family.retired.clear();
        }
        cache.live = tile;
        cache.changed();
        return cache;
    }

    // Mark the native SavedData once per save interval. No per-tick stack copies or NBT encoding.
    void changed() {
        if (!pending) {
            pending = true;
            family.manager.trackCache(id, this);
        }
    }

    UUID inventoryId() { return id; }

    private void capture() {
        if (live != null) settings = live.capture(this, live.getLevel().registryAccess());
    }

    void release(ProcessingController tile) {
        if (live == tile) {
            capture();
            live = null;
            changed();
        }
    }

    @Override public void save(HolderLookup.Provider lookup, CompoundTag tag) {
        capture();
        super.save(lookup, tag);
        tag.putString("Dimension", dimension);
        tag.putLongArray("Members", positions.toLongArray());
        tag.put("Settings", settings.copy());
        pending = false;
    }

    @Override public void load(HolderLookup.Provider lookup, CompoundTag tag) {
        super.load(lookup, tag);
        dimension = tag.getString("Dimension");
        id = tag.getUUID("inventory_id");
        settings = tag.getCompound("Settings").copy();
        var index = index();
        long[] saved = tag.getLongArray("Members");
        if (saved.length == 0) family.retired.add(id);
        for (long key : saved) {
            positions.add(key);
            index.put(key, id);
        }
    }
}
