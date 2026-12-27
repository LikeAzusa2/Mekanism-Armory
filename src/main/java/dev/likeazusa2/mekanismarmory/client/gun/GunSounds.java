package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.network.GunImpactPayload;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryRifleEffects;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Spatial sounds from accepted server effects. Invoke public methods on the client thread. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class GunSounds {
    private static final int MAX_SESSIONS = 32;
    private static final int MAX_AUDIBLE_LOOPS = 8;
    private static final int HEARTBEAT_TICKS = 20;
    private static final double LOOP_RANGE_SQUARED = 24 * 24;
    private static final Map<LoopKey, LoopSession> LOOPS = new HashMap<>();
    private static final Map<UUID, Long> ACID_CONTACTS = new HashMap<>();
    private static ClientLevel world;
    private static long ticks;

    private GunSounds() {
    }

    /** Exactly one report per accepted shot. Acid pressure is driven exclusively by streamLoop. */
    public static void playFire(ClientLevel level, GunMode mode, double x, double y, double z) {
        if (!valid(level, x, y, z) || mode == null || mode == GunMode.ACID || mode.isBeam()) {
            return;
        }
        SoundEvent sound = switch (mode) {
            case ARMOR_PIERCING -> ArmoryRifleEffects.FIRE_ARMOR_PIERCING.get();
            case EXPLOSIVE -> ArmoryRifleEffects.FIRE_EXPLOSIVE.get();
            default -> ArmoryRifleEffects.FIRE_NORMAL.get();
        };
        float volume = mode == GunMode.EXPLOSIVE ? 0.75F : 0.62F;
        level.playLocalSound(x, y, z, sound, SoundSource.PLAYERS, volume, 0.97F + level.random.nextFloat() * 0.06F, false);
    }

    /** Material IDs: 0 stone, 1 metal, 2 wood, 3 flesh, 4 water, 5 shield. */
    public static void playImpact(ClientLevel level, GunImpactPayload hit) {
        if (!valid(level, hit.x(), hit.y(), hit.z())) return;
        if (hit.mode() == GunMode.ACID) {
            // A single spray can hit a creature and the wall behind it on every pulse. Only the
            // leading splash is percussive. The stream and burn loops carry the sustained sound.
            syncWorld(level);
            if (distance(new Vec3(hit.x(), hit.y(), hit.z())) > 14 * 14
                  || ACID_CONTACTS.size() >= MAX_SESSIONS && !ACID_CONTACTS.containsKey(hit.shooterUuid())) return;
            if (ACID_CONTACTS.put(hit.shooterUuid(), ticks) == null) {
                level.playLocalSound(hit.x(), hit.y(), hit.z(), ArmorySounds.ACID_CONTACT.get(), SoundSource.PLAYERS, .33F, 1F, false);
            }
            return;
        }
        SoundEvent sound = switch (hit.material()) {
            case 1 -> ArmoryRifleEffects.IMPACT_METAL.get();
            case 2 -> ArmoryRifleEffects.IMPACT_WOOD.get();
            case 3 -> ArmoryRifleEffects.IMPACT_FLESH.get();
            case 4 -> ArmoryRifleEffects.IMPACT_WATER.get();
            case 5 -> ArmoryRifleEffects.IMPACT_SHIELD.get();
            default -> ArmoryRifleEffects.IMPACT_STONE.get();
        };
        float pitch = hit.mode() == GunMode.ARMOR_PIERCING ? 1.06F : 1F;
        level.playLocalSound(hit.x(), hit.y(), hit.z(), sound, SoundSource.PLAYERS, .42F,
              pitch * (0.96F + level.random.nextFloat() * 0.08F), false);
    }

    /** Update while the accepted acid stream is active (at least every 10 ticks); send false on stop. */
    public static void streamLoop(ClientLevel level, UUID shooter, Vec3 position, boolean active) {
        updateLoop(level, shooter, position, active, Loop.ACID);
    }

    /** Update at the burning target position at least every 10 ticks; send false when the burn ends. */
    public static void burnLoop(ClientLevel level, UUID target, Vec3 position, boolean active) {
        updateLoop(level, target, position, active, Loop.BURN);
    }

    static void beam(ClientLevel level, UUID id, Vec3 position, GunMode mode) {
        updateLoop(level, id, position, true, mode == GunMode.LASER ? Loop.LASER : Loop.RADIATION);
    }

    static void stopBeam(UUID id) {
        for (Loop type : BEAM_TYPES) {
            LoopSession previous = LOOPS.remove(new LoopKey(id, type));
            if (previous != null) stopInstance(previous);
        }
    }

    private static void updateLoop(ClientLevel level, UUID id, Vec3 position, boolean active, Loop type) {
        if (id == null || position == null || !valid(level, position.x, position.y, position.z)) {
            return;
        }
        syncWorld(level);
        LoopKey key = new LoopKey(id, type);
        if (!active) {
            if (type == Loop.ACID) ACID_CONTACTS.remove(id);
            LoopSession removed = LOOPS.remove(key);
            if (removed != null) {
                removed.position = position;
                finish(removed, true);
            }
            return;
        }
        LoopSession session = LOOPS.get(key);
        if (session == null) {
            if (distance(position) > LOOP_RANGE_SQUARED) {
                return;
            }
            if (LOOPS.size() >= MAX_SESSIONS) {
                var farthest = LOOPS.entrySet().stream().max(Comparator.comparingDouble(entry -> distance(entry.getValue().position))).orElseThrow();
                if (distance(farthest.getValue().position) <= distance(position)) {
                    return;
                }
                finish(farthest.getValue(), false);
                LOOPS.remove(farthest.getKey());
            }
            session = new LoopSession(type, position);
            LOOPS.put(key, session);
        }
        session.position = position;
        session.lastUpdate = ticks;
        if (session.sound != null) {
            session.sound.follow(position);
        }
    }

    // Collect all stream, burn and beam positions before starting voices. A far-to-near batch
    // must not play a start cue for every source temporarily ranked in the nearest eight.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ClientTickEvent.Post event) {
        syncWorld(Minecraft.getInstance().level);
        if (world == null) {
            return;
        }
        ticks++;
        if (!ACID_CONTACTS.isEmpty()) ACID_CONTACTS.values().removeIf(last -> ticks - last > 6);
        GunBeamRenderer.refreshSounds(world);
        if (LOOPS.isEmpty()) return;
        var iterator = LOOPS.entrySet().iterator();
        while (iterator.hasNext()) {
            LoopSession session = iterator.next().getValue();
            if (ticks - session.lastUpdate > (session.type.beam ? 0 : HEARTBEAT_TICKS)) {
                finish(session, true);
                iterator.remove();
            }
        }
        selectAudible();
    }

    private static void selectAudible() {
        // Reserve channels for the nearest sources; retain quiet sessions so culling never replays their startup cue.
        ArrayList<LoopSession> nearest = new ArrayList<>(LOOPS.values());
        Vec3 listener = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        nearest.sort(Comparator.comparingDouble((LoopSession session) -> listener.distanceToSqr(session.position))
              .thenComparing(session -> session.sound == null));
        int audible = 0;
        for (LoopSession session : nearest) {
            if (audible >= MAX_AUDIBLE_LOOPS || listener.distanceToSqr(session.position) > LOOP_RANGE_SQUARED
                  || ArmoryAudio.gain(session.type.event().getLocation().getPath()) <= 0) {
                stopInstance(session);
                continue;
            }
            audible++;
            if (session.sound == null) {
                if (!session.started && !session.type.beam) {
                    cue(session, session.type == Loop.BURN ? ArmoryRifleEffects.BURN_START.get() : ArmoryRifleEffects.ACID_START.get());
                    session.started = true;
                }
                session.sound = new FollowingLoop(session.type, session.position);
                session.playedAt = ticks;
                Minecraft.getInstance().getSoundManager().play(session.sound);
            } else if (ticks - session.playedAt > 5 && !Minecraft.getInstance().getSoundManager().isActive(session.sound)) {
                // Audio device/reload may drop a channel. Retry the loop only, never its startup transient.
                stopInstance(session);
            }
        }
    }

    private static double distance(Vec3 position) {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceToSqr(position);
    }

    private static void cue(LoopSession session, SoundEvent sound) {
        if (world != null && distance(session.position) <= LOOP_RANGE_SQUARED) {
            world.playLocalSound(session.position.x, session.position.y, session.position.z, sound, SoundSource.PLAYERS,
                  session.type == Loop.BURN ? 0.22F : 0.4F, 1F, false);
        }
    }

    private static void finish(LoopSession session, boolean cue) {
        boolean audible = session.sound != null;
        stopInstance(session);
        if (cue && audible && session.started) {
            cue(session, session.type == Loop.BURN ? ArmoryRifleEffects.BURN_STOP.get() : ArmoryRifleEffects.ACID_STOP.get());
        }
    }

    private static void stopInstance(LoopSession session) {
        if (session.sound != null) {
            session.sound.finish();
            Minecraft.getInstance().getSoundManager().stop(session.sound);
            session.sound = null;
        }
    }

    public static void clear() {
        for (LoopSession session : LOOPS.values()) {
            finish(session, false);
        }
        LOOPS.clear();
        ACID_CONTACTS.clear();
        world = null;
        ticks = 0;
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (event.getLevel() == world) {
            clear();
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    private static void syncWorld(ClientLevel level) {
        if (world != level) {
            clear();
            world = level;
        }
    }

    private static boolean valid(ClientLevel level, double x, double y, double z) {
        return level != null && Minecraft.getInstance().level == level && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }

    private enum Loop {
        ACID(false, .38F), BURN(false, .2F), LASER(true, .33F), RADIATION(true, .36F);

        final boolean beam;
        final float volume;

        Loop(boolean beam, float volume) {
            this.beam = beam;
            this.volume = volume;
        }

        SoundEvent event() {
            return switch (this) {
                case ACID -> ArmoryRifleEffects.ACID_LOOP.get();
                case BURN -> ArmoryRifleEffects.BURN_LOOP.get();
                case LASER -> ArmoryRifleEffects.FIRE_LASER.get();
                case RADIATION -> ArmoryRifleEffects.FIRE_RADIATION.get();
            };
        }
    }

    private static final Loop[] BEAM_TYPES = {Loop.LASER, Loop.RADIATION};

    private record LoopKey(UUID id, Loop type) {
    }

    private static final class LoopSession {
        private final Loop type;
        private Vec3 position;
        private long lastUpdate = ticks;
        private long playedAt;
        private boolean started;
        private FollowingLoop sound;

        private LoopSession(Loop type, Vec3 position) {
            this.type = type;
            this.position = position;
        }
    }

    private static final class FollowingLoop extends AbstractTickableSoundInstance {
        private final float targetVolume;

        private FollowingLoop(Loop type, Vec3 position) {
            super(type.event(), SoundSource.PLAYERS, RandomSource.create());
            looping = true;
            delay = 0;
            targetVolume = type.volume;
            volume = 0.01F;
            follow(position);
        }

        private void follow(Vec3 position) {
            x = position.x;
            y = position.y;
            z = position.z;
        }

        private void finish() {
            stop();
        }

        @Override
        public void tick() {
            volume = Math.min(targetVolume, volume + targetVolume * 0.25F);
        }
    }
}
