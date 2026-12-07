package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryRifleEffects;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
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
    private static ClientLevel world;
    private static long ticks;

    private GunSounds() {
    }

    /** Exactly one report per accepted shot. Acid pressure is driven exclusively by streamLoop. */
    public static void playFire(ClientLevel level, GunMode mode, double x, double y, double z) {
        if (!valid(level, x, y, z) || mode == null || mode == GunMode.ACID) {
            return;
        }
        SoundEvent sound = switch (mode) {
            case LASER -> ArmoryRifleEffects.FIRE_LASER.get();
            case RADIATION -> ArmoryRifleEffects.FIRE_RADIATION.get();
            case ARMOR_PIERCING -> ArmoryRifleEffects.FIRE_ARMOR_PIERCING.get();
            case EXPLOSIVE -> ArmoryRifleEffects.FIRE_EXPLOSIVE.get();
            default -> ArmoryRifleEffects.FIRE_NORMAL.get();
        };
        float volume = mode == GunMode.EXPLOSIVE ? 0.75F : mode == GunMode.RADIATION ? 0.42F : 0.62F;
        level.playLocalSound(x, y, z, sound, SoundSource.PLAYERS, volume, 0.97F + level.random.nextFloat() * 0.06F, false);
    }

    /** Existing reload sound and call signature are preserved. */
    public static void playReload(ClientLevel level, double x, double y, double z) {
        if (valid(level, x, y, z)) {
            level.playLocalSound(x, y, z, SoundEvents.CROSSBOW_LOADING_START.value(), SoundSource.PLAYERS, 0.7F, 1F, false);
        }
    }

    /** Material IDs: 0 stone, 1 metal, 2 wood, 3 flesh, 4 water, 5 shield. */
    public static void playImpact(ClientLevel level, GunMode mode, double x, double y, double z, int material) {
        if (!valid(level, x, y, z) || mode == null) {
            return;
        }
        SoundEvent sound = switch (material) {
            case 1 -> ArmoryRifleEffects.IMPACT_METAL.get();
            case 2 -> ArmoryRifleEffects.IMPACT_WOOD.get();
            case 3 -> ArmoryRifleEffects.IMPACT_FLESH.get();
            case 4 -> ArmoryRifleEffects.IMPACT_WATER.get();
            case 5 -> ArmoryRifleEffects.IMPACT_SHIELD.get();
            default -> ArmoryRifleEffects.IMPACT_STONE.get();
        };
        float pitch = switch (mode) {
            case LASER -> 1.12F;
            case RADIATION -> 0.92F;
            case ACID -> 0.85F;
            case ARMOR_PIERCING -> 1.06F;
            default -> 1F;
        };
        level.playLocalSound(x, y, z, sound, SoundSource.PLAYERS, mode == GunMode.ACID ? 0.22F : 0.42F,
              pitch * (0.96F + level.random.nextFloat() * 0.08F), false);
    }

    /** Update while the accepted acid stream is active (at least every 10 ticks); send false on stop. */
    public static void streamLoop(ClientLevel level, UUID shooter, Vec3 position, boolean active) {
        updateLoop(level, shooter, position, active, false);
    }

    /** Update at the burning target position at least every 10 ticks; send false when the burn ends. */
    public static void burnLoop(ClientLevel level, UUID target, Vec3 position, boolean active) {
        updateLoop(level, target, position, active, true);
    }

    private static void updateLoop(ClientLevel level, UUID id, Vec3 position, boolean active, boolean burn) {
        if (id == null || position == null || !valid(level, position.x, position.y, position.z)) {
            return;
        }
        syncWorld(level);
        LoopKey key = new LoopKey(id, burn);
        if (!active) {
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
            session = new LoopSession(burn, position);
            LOOPS.put(key, session);
        }
        session.position = position;
        session.lastUpdate = ticks;
        if (session.sound != null) {
            session.sound.follow(position);
        }
        selectAudible();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        syncWorld(Minecraft.getInstance().level);
        if (world == null) {
            return;
        }
        ticks++;
        var iterator = LOOPS.entrySet().iterator();
        while (iterator.hasNext()) {
            LoopSession session = iterator.next().getValue();
            if (ticks - session.lastUpdate > HEARTBEAT_TICKS) {
                finish(session, true);
                iterator.remove();
            }
        }
        selectAudible();
    }

    private static void selectAudible() {
        // Reserve channels for the nearest sources; retain quiet sessions so culling never replays their startup cue.
        ArrayList<LoopSession> nearest = new ArrayList<>(LOOPS.values());
        nearest.sort(Comparator.comparingDouble(session -> distance(session.position)));
        Set<LoopSession> audible = new HashSet<>();
        for (LoopSession session : nearest) {
            if (audible.size() >= MAX_AUDIBLE_LOOPS || distance(session.position) > LOOP_RANGE_SQUARED) {
                break;
            }
            audible.add(session);
        }
        for (LoopSession session : nearest) {
            if (!audible.contains(session)) {
                stopInstance(session);
                continue;
            }
            if (session.sound == null) {
                if (!session.started) {
                    cue(session, session.burn ? ArmoryRifleEffects.BURN_START.get() : ArmoryRifleEffects.ACID_START.get());
                    session.started = true;
                }
                session.sound = new FollowingLoop(session.burn, session.position);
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
                  session.burn ? 0.22F : 0.4F, 1F, false);
        }
    }

    private static void finish(LoopSession session, boolean cue) {
        stopInstance(session);
        if (cue && session.started) {
            cue(session, session.burn ? ArmoryRifleEffects.BURN_STOP.get() : ArmoryRifleEffects.ACID_STOP.get());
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

    private record LoopKey(UUID id, boolean burn) {
    }

    private static final class LoopSession {
        private final boolean burn;
        private Vec3 position;
        private long lastUpdate = ticks;
        private long playedAt;
        private boolean started;
        private FollowingLoop sound;

        private LoopSession(boolean burn, Vec3 position) {
            this.burn = burn;
            this.position = position;
        }
    }

    private static final class FollowingLoop extends AbstractTickableSoundInstance {
        private final float targetVolume;

        private FollowingLoop(boolean burn, Vec3 position) {
            super(burn ? ArmoryRifleEffects.BURN_LOOP.get() : ArmoryRifleEffects.ACID_LOOP.get(), SoundSource.PLAYERS, RandomSource.create());
            looping = true;
            delay = 0;
            targetVolume = burn ? 0.2F : 0.38F;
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
