package dev.likeazusa2.mekanismarmory.client.quantum;

import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Client-only charge hum of the Quantum Judgment action.
 *
 * <p>Only vanilla sounds are reused, so no audio file, sound registry entry or language key is
 * added. One tickable instance exists per acting player and is tagged with the
 * action sequence: a late echo of an older sequence can never stop or restart the current one, and
 * a released or cancelled action can never resurrect its hum. The loop is stopped for every
 * terminal stage, for every client-side invalidation (death, spectator, weapon switch, level change,
 * disconnect) and on resource/sound reload, so no ghost charge can keep playing.</p>
 */
public final class QuantumChargeSound {
    /**
     * Vanilla charge hum, referenced by its resource location so no sound event, registry entry or
     * audio resource of this mod is needed.
     */
    static final SoundEvent CHARGE_LOOP = SoundEvent.createVariableRangeEvent(
            ResourceLocation.withDefaultNamespace("block.beacon.ambient"));
    private static final float START_VOLUME = .16F;
    private static final float TARGET_VOLUME = .34F;
    private static final float START_PITCH = .82F;
    private static final float TARGET_PITCH = 1.24F;
    private static final int FADE_IN_TICKS = 2;
    private static final int RELEASE_FADE_TICKS = 2;
    private static final int CANCEL_FADE_TICKS = 3;
    /** Native charge length of the unit, used only to shape volume and pitch. */
    private static final float CHARGE_TICKS = 20F;

    private static final Map<UUID, ChargeLoop> ACTIVE = new HashMap<>();
    private static ClientLevel world;

    private QuantumChargeSound() {
    }

    /**
     * Starts or keeps the hum of exactly this action.
     *
     * @param player   exact acting player
     * @param sequence action sequence
     * @param startTick authoritative start tick, drives the charge ramp
     */
    public static void onStart(Player player, int sequence, long startTick) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || player == null || player.level() != minecraft.level) {
            return;
        }
        syncWorld();
        ChargeLoop existing = ACTIVE.get(player.getUUID());
        if (existing != null) {
            if (existing.sequence == sequence && isEngineActive(existing)) {
                return;
            }
            if (existing.sequence >= sequence && isEngineActive(existing)) {
                return;
            }
            existing.stopNow();
        }
        ChargeLoop loop = new ChargeLoop(player, sequence, startTick);
        ACTIVE.put(player.getUUID(), loop);
        minecraft.getSoundManager().play(loop);
    }

    /**
     * Fades the hum of exactly this action out. A stale sequence never touches the current hum.
     */
    public static void onStop(UUID player, int sequence) {
        ChargeLoop loop = ACTIVE.get(player);
        if (loop == null || loop.sequence != sequence) {
            return;
        }
        loop.fadeOut(RELEASE_FADE_TICKS);
    }

    /** Hard stop of exactly this action, used for cancellations. */
    public static void onCancel(UUID player, int sequence) {
        ChargeLoop loop = ACTIVE.get(player);
        if (loop == null || loop.sequence != sequence) {
            return;
        }
        loop.fadeOut(CANCEL_FADE_TICKS);
    }

    /** Drops every instance; used for level change, disconnect and reset. */
    public static void clearAll() {
        for (ChargeLoop loop : List.copyOf(ACTIVE.values())) {
            loop.stopNow();
        }
        ACTIVE.clear();
        world = null;
    }

    /**
     * Per client tick validation: instances whose owner is gone, dead, no longer holding the sword
     * or no longer owned by the sound engine are dropped, so a cancelled charge can never keep
     * humming.
     */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            clearAll();
            return;
        }
        syncWorld();
        for (ChargeLoop loop : List.copyOf(ACTIVE.values())) {
            if (!isEngineActive(loop)) {
                loop.stopNow();
                continue;
            }
            if (!valid(loop.owner)) {
                loop.fadeOut(CANCEL_FADE_TICKS);
            }
        }
    }

    private static void syncWorld() {
        ClientLevel current = Minecraft.getInstance().level;
        if (world == current) {
            return;
        }
        clearAll();
        world = current;
    }

    /**
     * True only while the sound engine still owns the instance. {@code SoundEngine.stopAll()} (a
     * reload or an audio device change) clears its channels without flagging the instance, so the
     * engine check is what separates a live loop from a dead entry.
     */
    private static boolean isEngineActive(ChargeLoop loop) {
        if (loop.finished() || loop.isStopped()) {
            return false;
        }
        return Minecraft.getInstance().getSoundManager().isActive(loop);
    }

    private static boolean valid(Player owner) {
        Minecraft minecraft = Minecraft.getInstance();
        Entity entity = minecraft.level == null ? null : minecraft.level.getEntity(owner.getId());
        return entity == owner
                && !owner.isRemoved()
                && owner.isAlive()
                && !owner.isSpectator()
                && owner.getMainHandItem().getItem() instanceof AtomicEdgeItem;
    }

    private static final class ChargeLoop extends AbstractTickableSoundInstance {
        private final UUID player;
        private final int sequence;
        private final long startTick;
        private final Player owner;
        private int fadeInTicks;
        private int fadeOutTicks = -1;
        private int fadeOutTotal = 1;
        private float fadeOutVolume;
        private boolean finished;

        private ChargeLoop(Player owner, int sequence, long startTick) {
            super(CHARGE_LOOP, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            this.player = owner.getUUID();
            this.owner = owner;
            this.sequence = sequence;
            this.startTick = startTick;
            this.looping = true;
            this.delay = 0;
            this.volume = 0F;
            this.pitch = START_PITCH;
            this.x = owner.getX();
            this.y = owner.getY();
            this.z = owner.getZ();
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            if (finished) {
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level == null || minecraft.player == null) {
                stopNow();
                return;
            }
            Entity entity = minecraft.level.getEntity(owner.getId());
            if (entity != owner || !valid(owner)) {
                fadeOut(CANCEL_FADE_TICKS);
            }
            this.x = owner.getX();
            this.y = owner.getY();
            this.z = owner.getZ();
            if (fadeOutTicks >= 0) {
                fadeOutTicks--;
                this.volume = fadeOutVolume * Math.max(0, fadeOutTicks) / fadeOutTotal;
                if (fadeOutTicks <= 0) {
                    stopNow();
                }
                return;
            }
            if (fadeInTicks < FADE_IN_TICKS) {
                fadeInTicks++;
            }
            float progress = progress();
            this.pitch = START_PITCH + (TARGET_PITCH - START_PITCH) * progress;
            this.volume = (START_VOLUME + (TARGET_VOLUME - START_VOLUME) * progress)
                    * (fadeInTicks / (float) FADE_IN_TICKS);
        }

        private float progress() {
            return Mth.clamp((owner.level().getGameTime() - startTick) / CHARGE_TICKS, 0F, 1F);
        }

        private void fadeOut(int ticks) {
            if (finished || fadeOutTicks >= 0) {
                return;
            }
            fadeOutTotal = Math.max(1, ticks);
            fadeOutTicks = fadeOutTotal;
            fadeOutVolume = this.volume;
        }

        private boolean finished() {
            return finished;
        }

        private void stopNow() {
            if (finished) {
                return;
            }
            finished = true;
            this.stop();
            ACTIVE.remove(player, this);
        }
    }
}
