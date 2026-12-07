package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.module.QuantumJudgmentUnit;
import dev.likeazusa2.mekanismarmory.common.network.QuantumAnimationPayload.Stage;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Common, server-only facade between the quantum release pipeline and the two client-bound visual payloads.
 *
 * <p>State is keyed by the exact {@link ServerPlayer} instance, never by entity id or UUID alone, so a respawn or a
 * different player with a recycled id cannot inherit an action. START captures the charge clock, the charge-start aim and
 * the exact main-hand stack. The first cut snapshot latches the release aim and release clock for the whole action, which
 * keeps all cuts and the single RELEASE on the same basis even if a death listener later changes the attacker's rotation.
 *
 * <p>This class is common code: it must stay free of Minecraft client classes. The only client-facing code lives in the
 * network dispatcher.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class QuantumVisuals {

    private static final Logger LOGGER = LoggerFactory.getLogger("MekanismArmory/QuantumVisuals");
    private static final double EPSILON = 1.0E-8D;
    private static final float BASE_TILT = 40.0F;
    private static final float MAX_YAW = 180.0F;
    private static final float MAX_PITCH = 90.0F;
    private static final long MAX_TICK = 9_000_000_000_000_000_000L;

    private static final Map<ServerPlayer, Action> ACTIONS = new IdentityHashMap<>();
    private static int nextSequence;

    private QuantumVisuals() {
    }

    /**
     * Announces a newly accepted quantum charge. A previous action of the same exact player is terminated first.
     */
    public static void start(ServerPlayer player) {
        if (player == null || player.isRemoved() || !player.isAlive() || !(player.level() instanceof ServerLevel level)) {
            return;
        }
        float startYaw = wrappedYaw(player.getYRot());
        float startPitch = player.getXRot();
        if (!validYaw(startYaw) || !validPitch(startPitch)) {
            return;
        }
        ItemStack sword = player.getMainHandItem();
        if (sword.isEmpty()) {
            return;
        }
        long startTick = Math.max(0L, level.getGameTime());
        if (startTick > MAX_TICK) {
            return;
        }
        Action action = new Action(player, level, sword, takeSequence(), startTick, startYaw, startPitch);
        QuantumAnimationPayload payload = animation(action, Stage.START, startYaw, startPitch, startTick);
        if (payload == null) {
            return;
        }
        Action previous = ACTIONS.remove(player);
        if (previous != null) {
            sendCancel(previous);
        }
        ACTIONS.put(player, action);
        sendToTracking(action, payload);
    }

    /**
     * Ends one action idempotently. The state is removed before the terminal CANCEL is sent, so a repeated cancel, or the
     * outer release cancel after a commit, cannot emit a second terminal event.
     */
    public static void cancel(ServerPlayer player) {
        if (player == null) {
            return;
        }
        Action action = ACTIONS.remove(player);
        if (action != null) {
            sendCancel(action);
        }
    }

    /**
     * Commits one action with exactly one RELEASE and the confirmed pre-death cuts. The state is removed before any packet
     * is sent, which makes the caller's final cancel a no-op. No target geometry is read here: the caller's cut list is the
     * only source of cut data. An empty cut list is still a successful release (a snapshot may have failed) and therefore
     * still receives the terminal RELEASE, but no cut payload is invented.
     */
    public static void committed(ServerPlayer player, List<QuantumCutPayload> cuts) {
        if (player == null) {
            return;
        }
        Action action = ACTIONS.remove(player);
        if (action == null) {
            return;
        }
        float yaw;
        float pitch;
        long releaseTick;
        if (action.releaseAimLatched) {
            yaw = action.eventYaw;
            pitch = action.eventPitch;
            releaseTick = action.releaseTick;
        } else {
            yaw = currentYaw(action.player, action.startYaw);
            pitch = currentPitch(action.player, action.startPitch);
            releaseTick = freshReleaseTick(action.level, action.startTick);
            action.latchAim(yaw, pitch, releaseTick);
        }
        QuantumAnimationPayload release = animation(action, Stage.RELEASE, yaw, pitch, releaseTick);
        if (release != null) {
            sendToTracking(action, release);
        }
        if (cuts == null) {
            return;
        }
        int sent = 0;
        for (QuantumCutPayload cut : cuts) {
            if (cut == null) {
                continue;
            }
            if (sent >= QuantumJudgmentUnit.MAX_TARGETS) {
                break;
            }
            sendToTracking(action, cut);
            sent++;
        }
    }

    /**
     * Captures one target's pre-death box, world cut anchor and the current release aim without mutating the target or the
     * level. The first snapshot of an action latches its release aim and release clock for all later cuts and RELEASE.
     *
     * @return the immutable cut, or {@code null} when the target or the generated geometry is unusable
     */
    @Nullable
    public static QuantumCutPayload snapshot(ServerPlayer attacker, LivingEntity target) {
        if (attacker == null || target == null || target == attacker || attacker.isRemoved() || !attacker.isAlive()) {
            return null;
        }
        if (!(attacker.level() instanceof ServerLevel level) || target.level() != level) {
            return null;
        }
        if (target.isRemoved() || !target.isAlive() || target.isDeadOrDying()) {
            return null;
        }
        float currentYaw = wrappedYaw(attacker.getYRot());
        float currentPitch = attacker.getXRot();
        if (!validYaw(currentYaw) || !validPitch(currentPitch)) {
            return null;
        }

        Action action = ACTIONS.get(attacker);
        float startYaw;
        float startPitch;
        long startTick;
        float releaseYaw;
        float releasePitch;
        if (action != null) {
            if (action.level != level) {
                return null;
            }
            if (!action.releaseAimLatched) {
                action.latchAim(currentYaw, currentPitch, freshReleaseTick(level, action.startTick));
            }
            startYaw = action.startYaw;
            startPitch = action.startPitch;
            //The cut clock is the release/cut time, not the charge start: a long but valid hold must still produce a fresh
            //mesh capture. The animation keeps action.startTick as its charge clock.
            startTick = action.releaseTick;
            releaseYaw = action.eventYaw;
            releasePitch = action.eventPitch;
        } else {
            //Standalone fallback for a snapshot without a facade START: keep the neutral DG tilt and use the current aim.
            startYaw = currentYaw;
            startPitch = currentPitch;
            startTick = Math.max(0L, level.getGameTime());
            releaseYaw = currentYaw;
            releasePitch = currentPitch;
        }

        Aim aim = aim(startYaw, startPitch, releaseYaw, releasePitch, attacker.getMainArm());
        if (aim == null) {
            return null;
        }
        AABB bounds = target.getBoundingBox();
        if (bounds == null) {
            return null;
        }
        double width = Math.max(bounds.getXsize(), bounds.getZsize());
        double height = bounds.getYsize();
        if (!Double.isFinite(width) || !Double.isFinite(height) || width <= 0.0D || height <= 0.0D) {
            return null;
        }
        Vec3 center = bounds.getCenter();
        Vec3 eye = attacker.getEyePosition();
        Vec3 anchor = bounds.clip(eye, center).orElse(center);
        if (!finite(anchor)) {
            return null;
        }
        Vec3 towardTarget = anchor.subtract(attacker.position());
        if (towardTarget.lengthSqr() < EPSILON) {
            towardTarget = anchor.subtract(eye);
        }
        if (!finite(towardTarget) || towardTarget.lengthSqr() < EPSILON) {
            return null;
        }
        towardTarget = towardTarget.normalize();
        Vec3 normal = aim.swipe().cross(towardTarget);
        if (!finite(normal) || normal.lengthSqr() < EPSILON) {
            //A target axis parallel to the swipe still gets a deterministic, usable plane normal.
            normal = towardTarget.cross(new Vec3(0.0D, 1.0D, 0.0D));
        }
        if (!finite(normal) || normal.lengthSqr() < EPSILON) {
            normal = towardTarget.cross(new Vec3(1.0D, 0.0D, 0.0D));
        }
        if (!finite(normal) || normal.lengthSqr() < EPSILON) {
            normal = new Vec3(1.0D, 0.0D, 0.0D);
        }
        normal = normal.normalize();
        if (!finite(normal)) {
            return null;
        }
        try {
            return new QuantumCutPayload(target.getId(), target.getUUID(), anchor.x, anchor.y, anchor.z,
                  (float) normal.x, (float) normal.y, (float) normal.z,
                  (float) aim.swipe().x, (float) aim.swipe().y, (float) aim.swipe().z,
                  (float) width, (float) height, startTick);
        } catch (IllegalArgumentException exception) {
            LOGGER.warn("Rejected invalid quantum cut snapshot for {}", target.getType(), exception);
            return null;
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Lifecycle
    // -----------------------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onPlayerDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerClone(PlayerEvent.Clone event) {
        if (event.isWasDeath() && event.getOriginal() instanceof ServerPlayer original) {
            cancel(original);
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player);
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        Iterator<Map.Entry<ServerPlayer, Action>> entries = ACTIONS.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<ServerPlayer, Action> entry = entries.next();
            if (entry.getValue().level == level) {
                entries.remove();
                sendCancel(entry.getValue());
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        List<Action> actions = List.copyOf(ACTIONS.values());
        ACTIONS.clear();
        for (Action action : actions) {
            sendCancel(action);
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Release aim and geometry
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * DG default aim: the swipe starts at the side of the main arm, keeps the horizontal plane at equal start/release
     * pitch, and tilts against the main arm by the clamped pitch change. This is not a fixed diagonal.
     */
    @Nullable
    private static Aim aim(float startYaw, float startPitch, float releaseYaw, float releasePitch, HumanoidArm arm) {
        if (!validYaw(startYaw) || !validPitch(startPitch) || !validYaw(releaseYaw) || !validPitch(releasePitch)) {
            return null;
        }
        double side = arm == HumanoidArm.RIGHT ? 1.0D : -1.0D;
        Vec3 forward = Vec3.directionFromRotation(releasePitch, Mth.wrapDegrees(releaseYaw));
        if (!finite(forward)) {
            return null;
        }
        double yawRadians = Math.toRadians(Mth.wrapDegrees(releaseYaw));
        Vec3 right = new Vec3(-Math.cos(yawRadians), 0.0D, -Math.sin(yawRadians));
        Vec3 up = right.cross(forward);
        if (!finite(right) || !finite(up) || up.lengthSqr() < EPSILON) {
            return null;
        }
        up = up.normalize();
        float tilt = Mth.clamp(startPitch - releasePitch, -BASE_TILT, BASE_TILT);
        double slope = Math.toRadians(tilt);
        Vec3 swipe = right.scale(side * Math.cos(slope)).add(up.scale(Math.sin(slope)));
        if (!finite(swipe) || swipe.lengthSqr() < EPSILON) {
            return null;
        }
        return new Aim(swipe);
    }

    private record Aim(Vec3 swipe) {
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Packet helpers
    // -----------------------------------------------------------------------------------------------------------------

    private static void sendCancel(Action action) {
        float yaw = currentYaw(action.player, action.startYaw);
        float pitch = currentPitch(action.player, action.startPitch);
        QuantumAnimationPayload payload = animation(action, Stage.CANCEL, yaw, pitch, eventTick(action));
        if (payload != null) {
            sendToTracking(action, payload);
        }
    }

    private static void sendToTracking(Action action, CustomPacketPayload payload) {
        try {
            if (action.player.level() == action.level) {
                PacketDistributor.sendToPlayersTrackingEntityAndSelf(action.player, payload);
            } else {
                //The player already left the action's level: a broadcast there is no longer meaningful, but the exact
                //player can still receive the terminal event of the action on its new connection.
                PacketDistributor.sendToPlayer(action.player, payload);
            }
        } catch (RuntimeException exception) {
            //Visual delivery is best effort and must never change the native release result.
            LOGGER.warn("Could not deliver quantum visual {} to {}", payload.type().id(), action.player.getName().getString(),
                  exception);
        }
    }

    @Nullable
    private static QuantumAnimationPayload animation(Action action, Stage stage, float eventYaw, float eventPitch,
          long eventTick) {
        try {
            return new QuantumAnimationPayload(action.player.getId(), action.player.getUUID(), action.sequence, stage,
                  action.startTick, action.startYaw, action.startPitch, eventTick, eventYaw, eventPitch);
        } catch (IllegalArgumentException exception) {
            LOGGER.warn("Rejected invalid quantum animation {} for {}", stage, action.player.getName().getString(),
                  exception);
            return null;
        }
    }

    private static long eventTick(Action action) {
        return Math.max(action.startTick, Math.max(0L, action.level.getGameTime()));
    }

    private static long freshReleaseTick(ServerLevel level, long actionStart) {
        return Math.max(actionStart, Math.max(0L, level.getGameTime()));
    }

    private static int takeSequence() {
        int sequence = ++nextSequence;
        if (sequence <= 0) {
            nextSequence = 1;
            sequence = 1;
        }
        return sequence;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Small numeric helpers
    // -----------------------------------------------------------------------------------------------------------------

    private static float wrappedYaw(float yaw) {
        return Mth.wrapDegrees(yaw);
    }

    private static float currentYaw(ServerPlayer player, float fallback) {
        float yaw = wrappedYaw(player.getYRot());
        return validYaw(yaw) ? yaw : fallback;
    }

    private static float currentPitch(ServerPlayer player, float fallback) {
        float pitch = player.getXRot();
        return validPitch(pitch) ? pitch : fallback;
    }

    private static boolean validYaw(float yaw) {
        return Float.isFinite(yaw) && Math.abs(yaw) <= MAX_YAW;
    }

    private static boolean validPitch(float pitch) {
        return Float.isFinite(pitch) && Math.abs(pitch) <= MAX_PITCH;
    }

    private static boolean finite(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    private static final class Action {

        private final ServerPlayer player;
        private final ServerLevel level;
        private final ItemStack sword;
        private final int sequence;
        private final long startTick;
        private final float startYaw;
        private final float startPitch;
        private boolean releaseAimLatched;
        private float eventYaw;
        private float eventPitch;
        private long releaseTick;

        private Action(ServerPlayer player, ServerLevel level, ItemStack sword, int sequence, long startTick,
              float startYaw, float startPitch) {
            this.player = player;
            this.level = level;
            this.sword = sword;
            this.sequence = sequence;
            this.startTick = startTick;
            this.startYaw = startYaw;
            this.startPitch = startPitch;
        }

        private void latchAim(float yaw, float pitch, long tick) {
            eventYaw = yaw;
            eventPitch = pitch;
            releaseTick = tick;
            releaseAimLatched = true;
        }
    }
}
