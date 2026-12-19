package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunActions;
import dev.likeazusa2.mekanismarmory.common.gun.GunMagazineVariant;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunShotSpec;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import java.util.UUID;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MOD-bus registration and the server-side send facade of the Meka-Rifle network protocol.
 *
 * <p>Two client-bound payloads ({@link GunShotPayload}, {@link GunReloadPayload}) and one serverbound payload
 * ({@link GunControlPayload}) are registered on a dedicated protocol namespace/version, distinct from the quantum
 * visuals protocol. The serverbound handler forwards the allowed intents to {@link GunActions}; it never reads a
 * target, position, direction, damage or count from the packet because the packet does not carry any. In particular,
 * {@code CANCEL_RELOAD} is bound server-side to the exact rifle of the live {@link GunActions} reload session, so a
 * delayed cancel can never cancel a reload of a different gun.
 *
 * <p>This class is common code. The only reference to a client class is inside the nested {@link ClientDispatch}, reached
 * only after the runtime dist check, so a dedicated server never loads a client class.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class GunNetwork {

    /** Protocol version of the gun channel; bump on any wire change. */
    private static final String VERSION = "7";
    private static final AtomicLong SHOT_IDS = new AtomicLong();
    private static final Logger LOGGER = LoggerFactory.getLogger("MekanismArmory/Beam");
    private static final int MAX_ACTIVE_BEAMS = 128;
    /** Server-only identity keys; integrated client entities never access this collection. */
    private static final Map<ServerPlayer, ActiveBeam> ACTIVE_BEAMS = new IdentityHashMap<>();

    public static long nextShotId() { return SHOT_IDS.incrementAndGet(); }

    private GunNetwork() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
              .playToClient(GunShotPayload.TYPE, GunShotPayload.STREAM_CODEC, GunNetwork::handleShot)
              .playToClient(GunReloadPayload.TYPE, GunReloadPayload.STREAM_CODEC, GunNetwork::handleReload)
              .playToClient(GunImpactPayload.TYPE, GunImpactPayload.STREAM_CODEC, GunNetwork::handleImpact)
              .playToClient(GunCorrosionPayload.TYPE, GunCorrosionPayload.STREAM_CODEC, GunNetwork::handleCorrosion)
              .playToClient(GunBeamStopPayload.TYPE, GunBeamStopPayload.STREAM_CODEC, GunNetwork::handleBeamStop)
              .playToServer(GunControlPayload.TYPE, GunControlPayload.STREAM_CODEC, GunNetwork::handleControl);
    }

    // ------------------------------------------------------------------ server -> client send facade

    /**
     * Announces one <em>accepted</em> shot to the shooter and every player tracking them. Called by the combat pipeline
     * only after the shot has been validated and committed; it never changes gameplay.
     *
     * @param shooter the exact shooter
     * @param mode    the shot's visual mode
     * @param from    real start endpoint (muzzle), already server-validated
     * @param to      real end endpoint (impact / range end), already wall-clipped
     */
    public static void sendShot(ServerPlayer shooter, GunMode mode, Vec3 from, Vec3 to) {
        sendShot(shooter, mode, from, to, nextShotId(), Vec3.ZERO, 96, -1);
    }

    public static void sendShot(ServerPlayer shooter, GunMode mode, Vec3 from, Vec3 to, long shotId, Vec3 velocity,
          double range, int projectileId) {
        if (shooter == null || mode == null || from == null || to == null) {
            return;
        }
        GunShotPayload payload;
        try {
            payload = new GunShotPayload(shooter.getId(), shooter.getUUID(), mode,
                  from.x, from.y, from.z, to.x, to.y, to.z, shotId, shooter.level().getGameTime(),
                  velocity.x, velocity.y, velocity.z, range, projectileId);
        } catch (IllegalArgumentException exception) {
            // A non-finite endpoint must never be broadcast; the shot itself already happened server-side.
            return;
        }
        for (ServerPlayer observer : ((ServerLevel) shooter.level()).players()) {
            if (observer == shooter || observer.distanceToSqr(from) <= 192 * 192 || observer.distanceToSqr(to) <= 128 * 128) {
                PacketDistributor.sendToPlayer(observer, payload);
                if (mode == GunMode.LASER || mode == GunMode.RADIATION) {
                    recordBeamRecipient(shooter, payload, observer);
                }
            }
        }
    }

    private static void recordBeamRecipient(ServerPlayer shooter, GunShotPayload shot, ServerPlayer recipient) {
        ActiveBeam beam = ACTIVE_BEAMS.get(shooter);
        if (beam != null && (beam.level != shooter.level() || beam.stack != shooter.getMainHandItem()
              || beam.slot != shooter.getInventory().selected || beam.mode != shot.mode())) {
            stopBeam(shooter);
            beam = null;
        }
        if (beam == null) {
            if (ACTIVE_BEAMS.size() >= MAX_ACTIVE_BEAMS) {
                stopBeam(ACTIVE_BEAMS.keySet().iterator().next());
            }
            beam = new ActiveBeam(shooter, shot.mode());
            ACTIVE_BEAMS.put(shooter, beam);
        }
        beam.lastShot = shot.shotId();
        beam.lastPulse = shot.gameTime();
        beam.recipients.add(recipient);
    }

    /** Checks only this player's accepted beam after the normal due-shot attempt; never performs combat or payment. */
    public static void tickBeam(ServerPlayer shooter) {
        ActiveBeam beam = ACTIVE_BEAMS.get(shooter);
        if (beam == null) {
            return;
        }
        long now = beam.level.getGameTime();
        int interval = beam.mode == GunMode.RADIATION ? GunShotSpec.RADIATION_INTERVAL_TICKS : GunShotSpec.LASER_INTERVAL_TICKS;
        if (shooter.level() != beam.level || shooter.getMainHandItem() != beam.stack
              || shooter.getInventory().selected != beam.slot || GunState.getMode(beam.stack) != beam.mode
              || !GunActions.isFiring(shooter) || GunActions.isReloading(shooter)
              || now < beam.lastPulse || now - beam.lastPulse >= interval) {
            stopBeam(shooter);
        }
    }

    /** Stops everyone who actually received this stream, including nearby observers outside the entity tracking set. */
    public static void stopBeam(ServerPlayer shooter) {
        ActiveBeam beam = ACTIVE_BEAMS.remove(shooter);
        if (beam == null) {
            return;
        }
        GunBeamStopPayload payload = new GunBeamStopPayload(shooter.getId(), shooter.getUUID(), beam.lastShot);
        for (ServerPlayer recipient : beam.recipients) {
            if (recipient.level() != beam.level || recipient.isRemoved() || recipient.connection == null) {
                continue;
            }
            try {
                PacketDistributor.sendToPlayer(recipient, payload);
            } catch (RuntimeException exception) {
                LOGGER.warn("Rifle beam stop delivery failed for {}", recipient.getUUID(), exception);
            }
        }
    }

    public static void clearBeams(ServerLevel level) {
        for (ServerPlayer shooter : ACTIVE_BEAMS.keySet().toArray(ServerPlayer[]::new)) {
            if (ACTIVE_BEAMS.get(shooter).level == level) {
                stopBeam(shooter);
            }
        }
    }

    public static void clearBeams() {
        ACTIVE_BEAMS.clear();
    }

    private static final class ActiveBeam {
        private final ServerLevel level;
        private final ItemStack stack;
        private final int slot;
        private final GunMode mode;
        private final Set<ServerPlayer> recipients = Collections.newSetFromMap(new IdentityHashMap<>());
        private long lastShot;
        private long lastPulse;

        private ActiveBeam(ServerPlayer shooter, GunMode mode) {
            level = (ServerLevel) shooter.level();
            stack = shooter.getMainHandItem();
            slot = shooter.getInventory().selected;
            this.mode = mode;
        }
    }

    public static void sendImpact(ServerLevel level, long shotId, UUID shooter, GunMode mode, Vec3 at, Vec3 normal,
          int material, int targetId, boolean accepted, float radius) {
        GunImpactPayload payload = new GunImpactPayload(shotId, shooter, mode, level.getGameTime(), at.x, at.y, at.z,
              normal.x, normal.y, normal.z, material, targetId, accepted, radius);
        PacketDistributor.sendToPlayersNear(level, null, at.x, at.y, at.z, 128, payload);
    }

    public static void sendCorrosion(LivingEntity target, int ticks, int armor, int burn) {
        if (target.level().isClientSide()) return;
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(target, new GunCorrosionPayload(target.getId(), target.getUUID(),
              Math.max(0, Math.min(60, ticks)), armor, burn));
    }

    /**
     * Announces the reload state of the shooter to the shooter and every player tracking them, so observers see the
     * third-person reload animation and the shooter's HUD shows progress.
     *
     * @param shooter        the exact shooter
     * @param reloading      whether a reload is currently in progress
     * @param remainingTicks remaining reload ticks, clamped into the protocol's sane window
     */
    public static void sendReload(ServerPlayer shooter, boolean reloading, int remainingTicks) {
        sendReload(shooter, reloading, remainingTicks, remainingTicks, reloading ? dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind.SWAP
              : dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind.NONE, 0, GunMode.LASER);
    }

    public static void sendReload(ServerPlayer shooter, boolean reloading, int remainingTicks, int totalTicks,
          dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind kind, int plannedRounds, GunMode mode) {
        if (shooter == null) {
            return;
        }
        int ticks = Math.max(0, Math.min(GunReloadPayload.MAX_RELOAD_TICKS, remainingTicks));
        GunReloadPayload payload = new GunReloadPayload(shooter.getId(), shooter.getUUID(), reloading, ticks,
              GunReloadPayload.NO_FAILURE, totalTicks, kind, plannedRounds, mode);
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(shooter, payload);
    }

    /**
     * Announces an authoritative failure to the shooter only. The failure is carried in a separate field of
     * {@link GunReloadPayload}, so it never resets the authoritative reload state on the client.
     *
     * @param shooter        the exact shooter
     * @param translationKey translation key of the failure message
     */
    public static void sendFailure(ServerPlayer shooter, String translationKey) {
        if (shooter == null || translationKey == null || translationKey.isEmpty()) {
            return;
        }
        GunReloadPayload payload;
        try {
            payload = GunReloadPayload.failure(shooter.getId(), shooter.getUUID(), translationKey);
        } catch (IllegalArgumentException exception) {
            // A malformed key is dropped rather than sent; the HUD simply shows no error.
            return;
        }
        PacketDistributor.sendToPlayer(shooter, payload);
    }

    // ------------------------------------------------------------------ client -> server handlers

    private static void handleControl(GunControlPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            switch (payload.action()) {
                case FIRE_DOWN -> GunActions.setFiring(player, true);
                case FIRE_UP -> GunActions.setFiring(player, false);
                case RELOAD -> GunActions.reload(player);
                case CANCEL_RELOAD -> GunActions.cancelReload(player);
                case RELOAD_NORMAL_MAGAZINE -> GunActions.reload(player, GunMagazineVariant.NORMAL);
                case RELOAD_HIGH_CAPACITY_MAGAZINE -> GunActions.reload(player, GunMagazineVariant.HIGH_CAPACITY);
            }
        });
    }

    private static void handleShot(GunShotPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) {
                ClientDispatch.onShot(payload);
            }
        });
    }

    private static void handleReload(GunReloadPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) {
                ClientDispatch.onReload(payload);
            }
        });
    }

    private static void handleImpact(GunImpactPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> { if (FMLEnvironment.dist.isClient()) ClientDispatch.onImpact(payload); });
    }

    private static void handleCorrosion(GunCorrosionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> { if (FMLEnvironment.dist.isClient()) ClientDispatch.onCorrosion(payload); });
    }

    private static void handleBeamStop(GunBeamStopPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> { if (FMLEnvironment.dist.isClient()) ClientDispatch.onBeamStop(payload); });
    }

    /**
     * Dedicated-server-safe client dispatch. This nested class has no static state and is only initialized when one of
     * its methods is actually invoked from the verified client branch above.
     */
    private static final class ClientDispatch {

        private static void onBeamStop(GunBeamStopPayload payload) {
            dev.likeazusa2.mekanismarmory.client.gun.GunBeamRenderer.onAuthoritativeStop(payload);
        }

        private static void onImpact(GunImpactPayload payload) {
            dev.likeazusa2.mekanismarmory.client.gun.RifleShotEffects.onImpact(payload);
        }

        private static void onCorrosion(GunCorrosionPayload payload) {
            dev.likeazusa2.mekanismarmory.client.gun.RifleCorrosionRenderer.onState(payload);
        }

        private static void onShot(GunShotPayload payload) {
            dev.likeazusa2.mekanismarmory.client.gun.GunClientState.onShot(payload);
        }

        private static void onReload(GunReloadPayload payload) {
            dev.likeazusa2.mekanismarmory.client.gun.GunClientState.onReload(payload);
        }
    }
}
