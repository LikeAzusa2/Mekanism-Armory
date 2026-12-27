package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import mekanism.common.config.MekanismConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/** One positional loop and at most one short cue, independent of the number of ports and outputs. */
public final class ProcessingSounds {
    private static final int RANGE = 22;
    private final BlockEntity owner;
    private final ArmorySounds.Cycle cycle;
    private final Vec3 center;
    private boolean running;
    private int changedTicks, checkDelay, spinUp;
    private SoundInstance loop, cue;

    public ProcessingSounds(BlockEntity owner, ArmorySounds.Cycle cycle, boolean active) {
        this.owner = owner;
        this.cycle = cycle;
        center = owner.getBlockPos().getCenter();
        running = active; // Chunk load resumes a loop without replaying the start.
    }

    public void update(boolean active) {
        // Five ticks between visual samples. Require a second sample to reject intermittent supply.
        if (running == active) {
            changedTicks = 0;
        } else if (++changedTicks >= (active ? 6 : 11)) {
            running = active;
            changedTicks = 0;
            boolean wasAudible = loop != null || cue != null;
            clear();
            if (audible() && (active || wasAudible)) {
                cue = play((active ? cycle.start() : cycle.stop()).get(), false, active ? .63F : .55F);
                spinUp = active ? 29 : 0;
            }
        }
        if (!running && cue == null) return;
        if (--checkDelay > 0) return;
        checkDelay = 5;
        if (!audible()) {
            clear();
            checkDelay = 15;
            return;
        }
        var manager = Minecraft.getInstance().getSoundManager();
        if (cue != null && !manager.isActive(cue)) cue = null;
        if (spinUp > 0) spinUp -= checkDelay;
        if (running && spinUp <= 0 && (loop == null || !manager.isActive(loop))) {
            loop = play(cycle.loop().get(), true, .42F);
        }
    }

    private boolean audible() {
        var mc = Minecraft.getInstance();
        return !owner.isRemoved() && mc.level == owner.getLevel() && mc.player != null
              && mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(center) < RANGE * RANGE
              && MekanismConfig.client.enableMachineSounds.get()
              && mc.options.getSoundSourceVolume(SoundSource.MASTER) > 0
              && mc.options.getSoundSourceVolume(SoundSource.BLOCKS) > 0
              && ArmoryAudio.gain(cycle.loop().get().getLocation().getPath()) > 0;
    }

    private SoundInstance play(SoundEvent event, boolean repeat, float volume) {
        var voice = new SimpleSoundInstance(event.getLocation(), SoundSource.BLOCKS, volume, 1F,
              SoundInstance.createUnseededRandom(), repeat, 0, SoundInstance.Attenuation.LINEAR,
              center.x, center.y, center.z, false);
        Minecraft.getInstance().getSoundManager().play(voice);
        return voice;
    }

    public void clear() {
        if (loop != null) Minecraft.getInstance().getSoundManager().stop(loop);
        if (cue != null) Minecraft.getInstance().getSoundManager().stop(cue);
        loop = cue = null;
        spinUp = checkDelay = 0;
    }
}
