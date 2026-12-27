package dev.likeazusa2.mekanismarmory.client.sniper;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.network.SniperImpactPayload;
import dev.likeazusa2.mekanismarmory.common.network.SniperShotPayload;
import dev.likeazusa2.mekanismarmory.common.network.SniperStatePayload;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperEffects;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

/** Actual accepted state/shot/contact sounds, with one bounded, weapon-bound charge voice per player. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class SniperSounds {
    private static final Map<UUID, Charge> CHARGES = new HashMap<>();
    private static ClientLevel world;
    private SniperSounds() { }

    public static void state(SniperStatePayload p) {
        sync();
        if (world == null) return;
        boolean charging = p.phase() == SniperPhase.CHARGING || p.phase() == SniperPhase.CHARGED;
        if (!charging || ArmoryAudio.gain("sniper.charge") == 0) { cancel(p.playerUuid()); return; }
        Player player = world.getPlayerByUUID(p.playerUuid());
        if (player == null || player.distanceToSqr(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()) > 32 * 32) return;
        long start = p.phaseStartTick() - (p.phase() == SniperPhase.CHARGED ? 30 : 0);
        Charge charge = CHARGES.get(p.playerUuid());
        if (charge == null || charge.start != start || !charge.weapon.equals(p.weaponId())) {
            cancel(p.playerUuid());
            if (CHARGES.size() >= 24) return;
            charge = new Charge(player, p.weaponId(), start);
            CHARGES.put(p.playerUuid(), charge);
            Minecraft.getInstance().getSoundManager().play(charge);
        }
        charge.lastPacket = world.getGameTime();
        charge.progress = Math.min(1, p.chargeTicks() / 30F);
        if (p.phase() == SniperPhase.CHARGED && !charge.ready) {
            charge.ready = true;
            play(player.position(), ArmorySniperEffects.READY.get(), .28F, 1);
        }
    }

    public static void fire(SniperShotPayload p) {
        sync(); cancel(p.shooter());
        play(p.origin(), p.ammo() == SniperAmmoType.NULLPOINT ? ArmorySniperEffects.NULLPOINT.get()
              : ArmorySniperEffects.STARPIERCER.get(), 1.7F, .985F + (p.shot().hashCode() & 7) * .004F);
    }

    public static void impact(SniperImpactPayload p) {
        if (p.material() == 6) return;
        SoundEvent sound = !p.accepted() && p.targetId() >= 0 ? ArmorySniperEffects.DEFLECT.get()
              : p.ammo() == SniperAmmoType.NULLPOINT ? ArmorySniperEffects.PHASE.get()
              : p.material() == 1 || p.material() == 5 ? ArmorySniperEffects.METAL.get()
              : p.material() == 2 || p.material() == 3 || p.material() == 4 ? ArmorySniperEffects.SOFT.get()
              : ArmorySniperEffects.STONE.get();
        play(p.point(), sound, .8F, .98F + p.index() * .035F);
    }

    private static void play(Vec3 position, SoundEvent sound, float volume, float pitch) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null) level.playLocalSound(position.x, position.y, position.z, sound, SoundSource.PLAYERS, volume, pitch, false);
    }
    public static void cancel(UUID player) {
        Charge old = CHARGES.remove(player);
        if (old != null) old.stopNow();
    }
    public static void clear() {
        CHARGES.values().forEach(Charge::stopNow); CHARGES.clear(); world = null;
    }
    private static void sync() {
        ClientLevel level = Minecraft.getInstance().level;
        if (world != level) { clear(); world = level; }
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        sync();
        CHARGES.entrySet().removeIf(e -> {
            Charge c = e.getValue();
            if (c.valid()) return false;
            c.stopNow(); return true;
        });
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    private static final class Charge extends AbstractTickableSoundInstance {
        final Player player;
        final UUID weapon;
        final long start;
        long lastPacket;
        float progress;
        boolean ready;
        int age;
        Charge(Player player, UUID weapon, long start) {
            super(ArmorySniperEffects.CHARGE.get(), SoundSource.PLAYERS, RandomSource.create());
            this.player = player; this.weapon = weapon; this.start = start;
            looping = true; delay = 0; volume = .01F; pitch = .65F;
            x = player.getX(); y = player.getEyeY(); z = player.getZ();
        }
        boolean valid() {
            return world != null && player.level() == world && world.getEntity(player.getId()) == player
                  && player.isAlive() && !player.isSpectator() && !player.isRemoved()
                  && player.getMainHandItem().getItem() instanceof MekaSniperItem
                  && weapon.equals(SniperState.getWeaponId(player.getMainHandItem()))
                  && world.getGameTime() - lastPacket <= 20 && !isStopped()
                  && (age < 3 || Minecraft.getInstance().getSoundManager().isActive(this));
        }
        @Override public void tick() {
            if (!valid()) { stop(); return; }
            age++;
            float p = ready ? 1 : Math.min(.999F, progress + Math.max(0, world.getGameTime() - lastPacket) / 30F);
            volume = Math.min(1, age / 3F) * (.10F + .14F * p);
            pitch = .65F + p * .75F;
            x = player.getX(); y = player.getEyeY(); z = player.getZ();
        }
        void stopNow() { stop(); }
    }

    @EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Resources {
        private Resources() { }
        @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) manager -> {
                SniperShotEffects.clear(); SniperSounds.clear();
            });
        }
    }
}
