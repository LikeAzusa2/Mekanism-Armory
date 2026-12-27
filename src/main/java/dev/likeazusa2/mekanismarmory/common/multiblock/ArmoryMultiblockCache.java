package dev.likeazusa2.mekanismarmory.common.multiblock;

import mekanism.common.lib.multiblock.MultiblockCache;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

/** Resource stacks are native cache data; paid process state is written once beside them, never per casing. */
public final class ArmoryMultiblockCache extends MultiblockCache<ArmoryMultiblockData> {
    private final MegastructureKind kind;
    private long progress, catalystTicks, generationRemaining;
    private int ignitionTicks;
    private int lunarParallel;
    private boolean enabled = true;
    private boolean muted;
    public ArmoryMultiblockCache(MegastructureKind kind) { this.kind = kind; }
    @Override public void sync(ArmoryMultiblockData data) {
        super.sync(data); progress = data.progress; catalystTicks = data.catalystTicks;
        generationRemaining = data.generationRemaining;
        lunarParallel = data.lunarParallel;
        ignitionTicks = data.ignitionTicks; enabled = data.enabled; muted = data.muted;
    }
    @Override public void apply(HolderLookup.Provider provider, ArmoryMultiblockData data) {
        super.apply(provider, data); data.progress = progress; data.catalystTicks = catalystTicks;
        data.generationRemaining = generationRemaining;
        data.lunarParallel = data.lunar ? lunarParallel : 0;
        data.ignitionTicks = ignitionTicks; data.enabled = enabled; data.muted = muted;
    }
    @Override public void merge(MultiblockCache<ArmoryMultiblockData> other, RejectContents rejected) {
        ArmoryMultiblockCache incoming = (ArmoryMultiblockCache) other;
        if (incoming.kind != kind) throw new IllegalArgumentException("Cannot merge different industrial processes");
        super.merge(other, rejected);
        // An empty frame cache must not reset an in-flight batch. Two paid caches pool their work.
        if (incoming.progress > 0) lunarParallel = progress == 0 ? incoming.lunarParallel : 0;
        progress = Math.addExact(progress, incoming.progress);
        catalystTicks = Math.addExact(catalystTicks, incoming.catalystTicks);
        generationRemaining = Math.addExact(generationRemaining, incoming.generationRemaining);
        int limit = kind == MegastructureKind.CORONA ? ArmoryMultiblockData.CORONA_IGNITION_TICKS : 200;
        ignitionTicks = Math.min(limit, ignitionTicks + incoming.ignitionTicks); enabled &= incoming.enabled;
        muted |= incoming.muted;
    }
    @Override public void save(HolderLookup.Provider provider, CompoundTag tag) {
        super.save(provider, tag); tag.putString("armory_process", kind.id); tag.putInt("armory_cache_version", 1);
        tag.putLong("armory_paid_ticks", progress); tag.putLong("armory_catalyst_ticks", catalystTicks);
        tag.putInt("armory_lunar_parallel", lunarParallel);
        if (kind == MegastructureKind.CORONA) tag.putLong("armory_unreleased_joules", generationRemaining);
        tag.putInt("armory_ignition_ticks", ignitionTicks); tag.putBoolean("armory_enabled", enabled);
        tag.putBoolean("armory_muted", muted);
    }
    @Override public void load(HolderLookup.Provider provider, CompoundTag tag) {
        super.load(provider, tag);
        if (tag.contains("armory_process") && !kind.id.equals(tag.getString("armory_process"))) throw new IllegalArgumentException("Wrong industrial process");
        if (tag.getInt("armory_cache_version") != 1) throw new IllegalArgumentException("Unknown industrial cache version");
        progress = tag.getLong("armory_paid_ticks"); catalystTicks = tag.getLong("armory_catalyst_ticks");
        lunarParallel = tag.getInt("armory_lunar_parallel");
        if (lunarParallel < 0 || lunarParallel > ArmoryMultiblockData.LUNAR_MAX_PARALLEL
              || lunarParallel > 0 && (kind != MegastructureKind.CONDENSER || progress == 0
              || progress >= lunarParallel * ArmoryMultiblockData.UNITS_PER_MB)) {
            throw new IllegalArgumentException("Corrupt lunar batch");
        }
        ignitionTicks = tag.getInt("armory_ignition_ticks"); enabled = tag.getBoolean("armory_enabled");
        muted = tag.getBoolean("armory_muted");
        generationRemaining = tag.getLong("armory_unreleased_joules");
        if (kind == MegastructureKind.CORONA) {
            if (progress != 0 || catalystTicks != 0 || ignitionTicks < 0 || ignitionTicks > ArmoryMultiblockData.CORONA_IGNITION_TICKS
                  || generationRemaining < 0) throw new IllegalArgumentException("Corrupt corona charge");
            return;
        }
        if (generationRemaining != 0) throw new IllegalArgumentException("Unexpected corona charge");
        if (progress < 0 || catalystTicks < 0 || ignitionTicks < 0 || ignitionTicks > 200
              || kind != MegastructureKind.FUSION && (catalystTicks != 0 || ignitionTicks != 0)
              || kind != MegastructureKind.CONDENSER && progress != 0) throw new IllegalArgumentException("Corrupt paid industrial progress");
    }
}
