package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.client.multiblock.ProcessingSounds;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** Only the controller owns a voice. Reuse its quantized visual update, including for late joiners. */
public abstract class ProcessingController extends BlockEntity {
    // One inventory per structure, independent of the number of ports or resonant components.
    public static final int POWER = 1_000_000_000;
    protected static final int MB_PER_BLOCK = 1_000_000;

    public abstract int tankCapacity();

    public final int energyCapacity() {
        return POWER + tankCapacity();
    }

    protected final int fillPercent(int amount) {
        return (int) Math.min(100L, Math.ceilDiv(100L * amount, tankCapacity()));
    }

    private final ArmorySounds.Cycle cycle;
    private ProcessingSounds audio;
    private boolean muted;
    final ProcessingCache.Family family;
    private ProcessingCache cache;
    private UUID inventoryId;
    private IndustrialFieldHazard hazard;

    // A single work tick can fall between both the visual sync and the codex's ten-tick poll.
    private long lastWork = Long.MIN_VALUE;
    public final boolean recentWork(long tick) { return lastWork >= tick - 10 && lastWork <= tick; }

    protected final void pulseField() {
        lastWork = level.getGameTime();
        if (hazard != null && level instanceof net.minecraft.server.level.ServerLevel server) hazard.tick(server, 0);
    }

    protected final boolean bindInventory(BlockPos min, BlockPos max) {
        var found = ProcessingCache.bind(this, min, max);
        if (found == null) return false;
        cache = found;
        hazard = new IndustrialFieldHazard(family, min, max, getBlockState().getValue(
              net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING).getAxis() == net.minecraft.core.Direction.Axis.X);
        inventoryId = found.inventoryId();
        return true;
    }

    @Override public void setChanged() {
        super.setChanged();
        if (cache != null) cache.changed();
    }

    private void releaseInventory() {
        lastWork = Long.MIN_VALUE;
        hazard = null;
        if (cache != null) {
            cache.release(this);
            cache = null;
        }
    }

    protected abstract void writeProcess(CompoundTag tag, HolderLookup.Provider lookup);
    protected abstract void readProcess(CompoundTag tag, HolderLookup.Provider lookup);
    protected abstract void writeTanks(ProcessingCache target, CompoundTag settings);
    protected abstract void readTanks(ProcessingCache source, CompoundTag settings, HolderLookup.Provider lookup);

    final CompoundTag capture(ProcessingCache target, HolderLookup.Provider lookup) {
        var settings = new CompoundTag();
        writeProcess(settings, lookup);
        writeSound(settings);
        target.getEnergyContainers(null).getFirst().setEnergy(settings.getInt("Energy"));
        settings.remove("Energy");
        writeTanks(target, settings);
        return settings;
    }

    final void restore(ProcessingCache source, CompoundTag settings, HolderLookup.Provider lookup) {
        settings.putInt("Energy", Math.toIntExact(source.getEnergyContainers(null).getFirst().getEnergy()));
        readTanks(source, settings, lookup);
        muted = settings.getBoolean("armory_muted");
        readProcess(settings, lookup);
    }

    protected ProcessingController(BlockEntityType<?> type, BlockPos pos, BlockState state, ArmorySounds.Cycle cycle, ProcessingCache.Family family) {
        super(type, pos, state);
        this.cycle = cycle;
        this.family = family;
    }

    public abstract boolean covers(BlockPos pos);

    protected abstract boolean processingVisual();
    public final boolean processing() { return processingVisual(); }

    /** Read-only, requested by a nearby field codex. Never changes the selected recipe or refreshes caches. */
    public abstract void writeDiagnostics(CompoundTag out);

    protected static void writeDiagnostics(CompoundTag out, int status, boolean enabled, boolean power, boolean fuel) {
        out.putBoolean("enabled", enabled);
        out.putBoolean("power", power || status == 8);
        out.putBoolean("fuel", fuel || status == 8);
        out.putBoolean("running", status == 8);
        out.putString("status", switch (status) {
            case 1 -> "disabled";
            case 2 -> "no_fuel";
            case 6 -> "no_power";
            case 7 -> "output_full";
            case 8 -> "running";
            default -> "idle";
        });
    }

    public final boolean muted() { return muted; }

    final void toggleMute() {
        muted = !muted;
        setChanged();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    private void writeSound(CompoundTag tag) {
        if (muted) tag.putBoolean("armory_muted", true);
    }

    @Override protected void saveAdditional(CompoundTag tag, HolderLookup.Provider lookup) {
        super.saveAdditional(tag, lookup);
        // Only an unformed legacy machine may still have resources without a native cache.
        if (inventoryId != null) tag.putUUID("inventory_id", inventoryId);
        else {
            writeSound(tag);
            writeProcess(tag, lookup);
        }
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider lookup) {
        var tag = new CompoundTag();
        writeSound(tag);
        return tag;
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider lookup) {
        super.loadAdditional(tag, lookup);
        if (tag.hasUUID("inventory_id")) inventoryId = tag.getUUID("inventory_id");
        if (!tag.contains("Visual") && !tag.contains("Energy")) return;
        readProcess(tag, lookup);
        muted = tag.getBoolean("armory_muted");
        if (muted) clearAudio();
    }

    public final void tickAudio() {
        if (muted) return;
        boolean active = processingVisual();
        if (audio == null) audio = new ProcessingSounds(this, cycle, active);
        audio.update(active);
    }

    private void clearAudio() {
        if (audio != null) {
            audio.clear();
            audio = null;
        }
    }

    @Override public void setRemoved() {
        releaseInventory();
        clearAudio();
        super.setRemoved();
    }

    @Override public void onChunkUnloaded() {
        releaseInventory();
        clearAudio();
        super.onChunkUnloaded();
    }
}
