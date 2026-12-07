package dev.likeazusa2.mekanismarmory.common.multiblock;

import mekanism.common.lib.multiblock.MultiblockCache;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;

/** Resource stacks are native cache data; paid process state is written once beside them, never per casing. */
public final class ArmoryMultiblockCache extends MultiblockCache<ArmoryMultiblockData> {
    private final MegastructureKind kind;
    private long progress, catalystTicks;
    private int ignitionTicks;
    private boolean enabled = true;
    public ArmoryMultiblockCache(MegastructureKind kind) { this.kind = kind; }
    @Override public void sync(ArmoryMultiblockData data) {
        super.sync(data); progress = data.progress; catalystTicks = data.catalystTicks;
        ignitionTicks = data.ignitionTicks; enabled = data.enabled;
    }
    @Override public void apply(HolderLookup.Provider provider, ArmoryMultiblockData data) {
        super.apply(provider, data); data.progress = progress; data.catalystTicks = catalystTicks;
        data.ignitionTicks = ignitionTicks; data.enabled = enabled;
    }
    @Override public void merge(MultiblockCache<ArmoryMultiblockData> other, RejectContents rejected) {
        ArmoryMultiblockCache incoming = (ArmoryMultiblockCache) other;
        if (incoming.kind != kind) throw new IllegalArgumentException("Cannot merge different industrial processes");
        super.merge(other, rejected); progress = Math.addExact(progress, incoming.progress);
        catalystTicks = Math.addExact(catalystTicks, incoming.catalystTicks);
        ignitionTicks = Math.min(200, ignitionTicks + incoming.ignitionTicks); enabled &= incoming.enabled;
    }
    @Override public void save(HolderLookup.Provider provider, CompoundTag tag) {
        super.save(provider, tag); tag.putString("armory_process", kind.id); tag.putInt("armory_cache_version", 1);
        tag.putLong("armory_paid_ticks", progress); tag.putLong("armory_catalyst_ticks", catalystTicks);
        tag.putInt("armory_ignition_ticks", ignitionTicks); tag.putBoolean("armory_enabled", enabled);
    }
    @Override public void load(HolderLookup.Provider provider, CompoundTag tag) {
        super.load(provider, tag);
        if (tag.contains("armory_process") && !kind.id.equals(tag.getString("armory_process"))) throw new IllegalArgumentException("Wrong industrial process");
        if (tag.getInt("armory_cache_version") != 1) throw new IllegalArgumentException("Unknown industrial cache version");
        progress = tag.getLong("armory_paid_ticks"); catalystTicks = tag.getLong("armory_catalyst_ticks");
        ignitionTicks = tag.getInt("armory_ignition_ticks"); enabled = tag.getBoolean("armory_enabled");
        if (progress < 0 || catalystTicks < 0 || ignitionTicks < 0 || ignitionTicks > 200
              || kind != MegastructureKind.FUSION && (catalystTicks != 0 || ignitionTicks != 0)
              || kind != MegastructureKind.CONDENSER && progress != 0) throw new IllegalArgumentException("Corrupt paid industrial progress");
    }
}
