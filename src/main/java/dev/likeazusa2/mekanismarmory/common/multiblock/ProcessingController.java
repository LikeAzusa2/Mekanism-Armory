package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.client.multiblock.ProcessingSounds;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/** Only the controller owns a voice. Reuse its quantized visual update, including for late joiners. */
public abstract class ProcessingController extends BlockEntity {
    private final ArmorySounds.Cycle cycle;
    private ProcessingSounds audio;
    private boolean muted;

    protected ProcessingController(BlockEntityType<?> type, BlockPos pos, BlockState state, ArmorySounds.Cycle cycle) {
        super(type, pos, state);
        this.cycle = cycle;
    }

    protected abstract boolean processingVisual();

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
        writeSound(tag);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider lookup) {
        var tag = new CompoundTag();
        writeSound(tag);
        return tag;
    }

    @Override protected void loadAdditional(CompoundTag tag, HolderLookup.Provider lookup) {
        super.loadAdditional(tag, lookup);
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
        clearAudio();
        super.setRemoved();
    }

    @Override public void onChunkUnloaded() {
        clearAudio();
        super.onChunkUnloaded();
    }
}
