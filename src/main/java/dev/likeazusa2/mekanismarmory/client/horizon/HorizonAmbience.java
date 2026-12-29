package dev.likeazusa2.mekanismarmory.client.horizon;

import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;

/** One listener-relative stream, including on login inside the outpost. */
final class HorizonAmbience extends AbstractTickableSoundInstance {
    private static HorizonAmbience current;
    private static int retry;
    private float fade;
    private boolean departing;

    private HorizonAmbience() {
        super(ArmorySounds.HORIZON_AMBIENCE.get(), SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
        relative = true;
        attenuation = Attenuation.NONE;
        looping = true;
        volume = .001F;
    }

    static void update(Minecraft mc, boolean returning) {
        if (mc.level == null || mc.player == null || !HorizonSky.ID.equals(mc.level.dimension().location())
              || mc.options.getSoundSourceVolume(SoundSource.AMBIENT) == 0
              || mc.options.getSoundSourceVolume(SoundSource.MASTER) == 0 || ArmoryAudio.gain("horizon.ambience") == 0) {
            clear();
            return;
        }
        if (current != null) current.departing = returning;
        if (retry > 0) {
            retry--;
            return;
        }
        // A resource reload can discard the stream without a dimension change.
        if (current != null && mc.getSoundManager().isActive(current)) return;
        if (returning) return;
        current = new HorizonAmbience();
        mc.getSoundManager().play(current);
        retry = 40;
    }

    static void clear() {
        if (current != null) {
            Minecraft.getInstance().getSoundManager().stop(current);
            current = null;
        }
        retry = 0;
    }

    @Override public void tick() {
        if (current != this) {
            stop();
            return;
        }
        // Leave the helmet restart audible. Return transit lasts 40 ticks.
        fade = Mth.clamp(fade + (departing ? -1F / 30 : 1F / 88), 0, 1);
        volume = .001F + .35F * fade * fade * (3 - 2 * fade);
    }
}
