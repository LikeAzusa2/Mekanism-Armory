package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockTile;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import mekanism.common.config.MekanismConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** One local voice per formed controller. The field center has no tile for Mekanism's tile sound map. */
public final class LunarSounds {
    private static final int RANGE = 36;
    private final ArmoryMultiblockTile owner;
    private final Vec3 center;
    private Voice transientSound, hum;
    private boolean running, charged;
    private int retry;
    private int idleTicks = 8;

    public LunarSounds(ArmoryMultiblockTile owner, boolean running) {
        this.owner = owner;
        this.running = running; // Joining an already running array should not broadcast a fresh ignition.
        var data = owner.getMultiblock();
        center = Vec3.atCenterOf(data.getMinPos()).lerp(Vec3.atCenterOf(data.getMaxPos()), .5);
    }

    private boolean audible(Minecraft mc) {
        return mc.level == owner.getLevel() && !owner.isRemoved() && mc.player != null
              && mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(center) < RANGE * RANGE
              && MekanismConfig.client.enableMachineSounds.get() && ArmoryAudio.gain("lunar.hum") > 0
              && mc.options.getSoundSourceVolume(SoundSource.BLOCKS) > 0
              && mc.options.getSoundSourceVolume(SoundSource.MASTER) > 0;
    }

    public void update(boolean active) {
        boolean start = active && !running && owner.previousEffect < .001F && idleTicks == 8;
        idleTicks = active ? 0 : Math.min(idleTicks + 1, 8);
        boolean release = !active && running && charged;
        running = active;
        // A starved machine flickering between ticks cannot retrigger either cue.
        if (active && owner.effect >= .99F) charged = true;
        if (!active) charged = false;
        if (!active && transientSound == null && hum == null && !release) return;

        Minecraft mc = Minecraft.getInstance();
        if (!audible(mc)) {
            clear();
            return;
        }
        var manager = mc.getSoundManager();
        if (transientSound != null && (transientSound.isStopped() || transientSound.start != active)) {
            transientSound.finish();
            transientSound = null;
        }
        if (start || release) {
            transientSound = new Voice(start ? ArmorySounds.LUNAR_START.get() : ArmorySounds.LUNAR_STOP.get(),
                  false, start, start ? .78F : .65F);
            manager.play(transientSound);
        }
        // Overlap the last 12 ticks of the spin-up. Retry only the bed after a sound engine reload.
        if (owner.effect <= .72F) {
            if (hum != null) hum.finish();
            hum = null;
            retry = 0;
        } else if (active && --retry <= 0) {
            retry = 10;
            if (hum == null || hum.isStopped() || !manager.isActive(hum)) {
                hum = new Voice(ArmorySounds.LUNAR_HUM.get(), true, false, humVolume());
                manager.play(hum);
            }
        }
    }

    private float humVolume() {
        return .48F * Mth.clamp((owner.effect - .72F) / .28F, 0F, 1F);
    }

    public void clear() {
        if (transientSound != null) transientSound.finish();
        if (hum != null) hum.finish();
        transientSound = hum = null;
        retry = 0;
    }

    private final class Voice extends AbstractTickableSoundInstance {
        private final boolean start;
        private int age;

        Voice(SoundEvent event, boolean loop, boolean start, float gain) {
            super(event, SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
            this.start = start;
            looping = loop;
            volume = gain;
            x = center.x;
            y = center.y;
            z = center.z;
        }

        void finish() {
            stop();
        }

        @Override public void tick() {
            if (owner.isRemoved() || owner.getLevel() != Minecraft.getInstance().level || !owner.getMultiblock().isFormed()) {
                stop();
            } else if (looping) {
                volume = humVolume();
            } else if (++age > (start ? 44 : 26)) {
                stop();
            }
        }
    }
}
