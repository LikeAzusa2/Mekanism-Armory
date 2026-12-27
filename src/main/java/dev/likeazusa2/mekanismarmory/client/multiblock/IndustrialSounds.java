package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockTile;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import mekanism.common.config.MekanismConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;

/** Short positional cues only. Mekanism retains ownership of the continuous tile sound. */
public final class IndustrialSounds {
    private final ArmoryMultiblockTile owner;
    private boolean running;
    private int changedTicks;
    private SoundInstance cue;

    public IndustrialSounds(ArmoryMultiblockTile owner, boolean active) {
        this.owner = owner;
        running = active; // Loading a running controller is not a new start.
    }

    public void update(boolean active) {
        if (active == running) {
            changedTicks = 0;
            return;
        }
        // Ignore isolated work ticks and momentary gaps in the fuel or power supply.
        if (++changedTicks < (active ? 3 : 6)) return;
        changedTicks = 0;
        running = active;
        clear();

        var mc = Minecraft.getInstance();
        var pos = owner.getBlockPos().getCenter();
        var kind = owner.kind();
        int range = kind == MegastructureKind.FUSION || kind == MegastructureKind.CORONA ? 28 : 24;
        if (!MekanismConfig.client.enableMachineSounds.get() || mc.player == null
              || mc.gameRenderer.getMainCamera().getPosition().distanceToSqr(pos) >= range * range
              || mc.level != owner.getLevel() || mc.options.getSoundSourceVolume(SoundSource.BLOCKS) == 0
              || mc.options.getSoundSourceVolume(SoundSource.MASTER) == 0) return;
        var event = switch (kind) {
            case FUSION -> active ? ArmorySounds.FUSION_START : ArmorySounds.FUSION_STOP;
            case CORONA -> active ? ArmorySounds.CORONA_START : ArmorySounds.CORONA_STOP;
            case SYNTHESIS -> active ? ArmorySounds.SYNTHESIS_START : ArmorySounds.SYNTHESIS_STOP;
            case CONDENSER -> active ? ArmorySounds.CONDENSER_START : ArmorySounds.CONDENSER_STOP;
        };
        var id = event.get().getLocation();
        if (ArmoryAudio.gain(id.getPath()) == 0) return;
        cue = new SimpleSoundInstance(id, SoundSource.BLOCKS, active ? .76F : .70F, 1F,
              SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.LINEAR, pos.x, pos.y, pos.z, false);
        mc.getSoundManager().play(cue);
    }

    public void clear() {
        if (cue != null) {
            Minecraft.getInstance().getSoundManager().stop(cue);
            cue = null;
        }
    }
}
