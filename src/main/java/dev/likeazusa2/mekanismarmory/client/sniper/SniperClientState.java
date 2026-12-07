package dev.likeazusa2.mekanismarmory.client.sniper;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.network.SniperStatePayload;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperShotSpec;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import org.jetbrains.annotations.Nullable;

/** Presentation of real server snapshots, keyed by both shooter and persistent weapon identity. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class SniperClientState {
    private static final Map<Key, State> STATES = new HashMap<>();
    private static ClientLevel stateWorld;

    private SniperClientState() { }

    public static void onState(SniperStatePayload payload) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(() -> onState(payload));
            return;
        }
        if (mc.level == null) return;
        observeWorld();
        var entity = mc.level.getEntity(payload.playerId());
        if (entity != null && !entity.getUUID().equals(payload.playerUuid())) return;
        Key key = new Key(payload.playerUuid(), payload.weaponId());
        State previous = STATES.get(key);
        if (previous != null && payload.sequence() <= previous.payload.sequence()) return;
        double now = clientTicks(0);
        State state = new State(payload, now);
        if (previous != null) {
            state.release = previous.release;
            state.cancelledPhase = previous.cancelledPhase;
            state.cancelledStart = previous.cancelledStart;
            state.failure = previous.failure;
            state.failureUntil = previous.failureUntil;
            if (charging(previous.payload.phase()) && payload.phase() == SniperPhase.IDLE) {
                // A cancelled/early release must never sample the full marker at charge_release time zero.
                state.release = new Release(now, cancelled(previous) && previous.release != null ? previous.release.from : progress(previous, 0));
            }
        }
        if (payload.hasFailure()) {
            state.failure = payload.failureKey();
            state.failureUntil = now + 60;
        }
        STATES.put(key, state);
        if (cancelled(state)) SniperSounds.cancel(payload.playerUuid());
        else SniperSounds.state(payload);
    }

    /** Exact received packet; safe for a scratch QA harness to inspect without manufacturing server state. */
    @Nullable
    public static SniperStatePayload serverStateFor(UUID player, ItemStack weapon) {
        State state = state(player, weapon);
        return state == null ? null : state.payload;
    }

    public static SniperPhase phaseFor(UUID player, ItemStack weapon) {
        return phaseFor(player, weapon, 0);
    }

    public static SniperPhase phaseFor(UUID player, ItemStack weapon, float partialTick) {
        State state = state(player, weapon);
        if (state == null || cancelled(state)) return SniperPhase.IDLE;
        double elapsed = elapsed(state, partialTick);
        // The two mechanical windows are fixed by the server contract; late phase packets do not freeze a bolt.
        if (state.payload.phase() == SniperPhase.FIRE && elapsed >= 6) {
            return elapsed < 30 ? SniperPhase.BOLT : SniperPhase.RECOVERY;
        }
        if (state.payload.phase() == SniperPhase.BOLT && elapsed >= 24) return SniperPhase.RECOVERY;
        if (state.payload.phase() == SniperPhase.RECOVERY && elapsed >= state.payload.durationTicks()) return SniperPhase.IDLE;
        return state.payload.phase();
    }

    public static double phaseElapsedTicksFor(UUID player, ItemStack weapon, float partialTick) {
        State state = state(player, weapon);
        if (state == null || cancelled(state)) return 0;
        double elapsed = elapsed(state, partialTick);
        if (state.payload.phase() == SniperPhase.FIRE && elapsed >= 6) return elapsed < 30 ? elapsed - 6 : elapsed - 30;
        if (state.payload.phase() == SniperPhase.BOLT && elapsed >= 24) return elapsed - 24;
        return elapsed;
    }

    public static float chargeProgressFor(UUID player, ItemStack weapon, float partialTick) {
        State state = state(player, weapon);
        return state == null || cancelled(state) ? 0 : progress(state, partialTick);
    }

    private static float progress(State state, float partialTick) {
        if (state.payload.phase() == SniperPhase.CHARGED || state.payload.chargeTicks() == 30) return 1;
        if (state.payload.phase() != SniperPhase.CHARGING) return 0;
        // Smooth between actual packets, but only an authoritative full-charge packet can reveal charge_ready.
        double sincePacket = Math.max(0, clientTicks(partialTick) - state.receivedTick);
        return (float) Math.clamp((state.payload.chargeTicks() + sincePacket) / 30D, 0, 29.999D / 30D);
    }

    static void cancelLocal(UUID player, ItemStack weapon) {
        State state = state(player, weapon);
        if (state == null || !cancellable(state.payload.phase()) || cancelled(state)) return;
        state.release = new Release(clientTicks(0), progress(state, 0));
        state.cancelledPhase = state.payload.phase();
        state.cancelledStart = actionStart(state.payload);
        SniperSounds.cancel(player);
    }

    @Nullable
    static Release releaseFor(UUID player, ItemStack weapon, float partialTick) {
        State state = state(player, weapon);
        if (state == null || state.release == null || clientTicks(partialTick) - state.release.startTick >= 6) return null;
        return state.release;
    }

    @Nullable
    public static Component failureFor(UUID player, ItemStack weapon) {
        String key = failureKeyFor(player, weapon);
        return key == null ? null : Component.translatable(key);
    }

    /** Untranslated server reason for numeric-only native HUD icons. */
    @Nullable
    public static String failureKeyFor(UUID player, ItemStack weapon) {
        State state = state(player, weapon);
        return state == null || state.failure.isEmpty() || clientTicks(0) >= state.failureUntil
              ? null : state.failure;
    }

    public static boolean busyFor(UUID player, ItemStack weapon, float partialTick) {
        return switch (phaseFor(player, weapon, partialTick)) {
            case FIRE, BOLT, RELOAD_TACTICAL, RELOAD_EMPTY, RELOAD_LOOSE, RELOAD_FILL_SWAP -> true;
            default -> false;
        };
    }

    public static double clientTicks(float partialTick) {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime() + Mth.clamp(partialTick, 0, 1);
    }

    private static double elapsed(State state, float partialTick) {
        return Math.max(0, state.payload.serverTick() - state.payload.phaseStartTick()
              + clientTicks(partialTick) - state.receivedTick);
    }

    private static boolean cancelled(State state) {
        return (state.payload.phase() == state.cancelledPhase || charging(state.payload.phase()) && charging(state.cancelledPhase))
              && actionStart(state.payload) == state.cancelledStart;
    }

    private static long actionStart(SniperStatePayload payload) {
        // CHARGED starts thirty ticks after CHARGING; both snapshots still describe the same physical hold.
        return payload.phaseStartTick() - (payload.phase() == SniperPhase.CHARGED ? SniperShotSpec.CHARGE_TICKS : 0);
    }

    private static boolean charging(SniperPhase phase) {
        return phase == SniperPhase.CHARGING || phase == SniperPhase.CHARGED;
    }

    private static boolean cancellable(SniperPhase phase) {
        return charging(phase) || reloading(phase);
    }

    public static boolean reloading(SniperPhase phase) {
        return phase == SniperPhase.RELOAD_EMPTY || phase == SniperPhase.RELOAD_TACTICAL
              || phase == SniperPhase.RELOAD_LOOSE || phase == SniperPhase.RELOAD_FILL_SWAP;
    }

    @Nullable
    private static State state(UUID player, ItemStack weapon) {
        observeWorld();
        UUID weaponId = SniperState.getWeaponId(weapon);
        return player == null || weaponId == null ? null : STATES.get(new Key(player, weaponId));
    }

    @SubscribeEvent
    public static void loggingIn(ClientPlayerNetworkEvent.LoggingIn event) { clear(); }

    @SubscribeEvent
    public static void loggingOut(ClientPlayerNetworkEvent.LoggingOut event) { clear(); }

    private static void clear() {
        STATES.clear();
        stateWorld = null;
        SniperControls.reset();
        SniperView.reset();
        SniperSounds.clear();
        SniperShotEffects.clear();
    }

    private static void observeWorld() {
        ClientLevel current = Minecraft.getInstance().level;
        if (stateWorld != current) {
            STATES.clear();
            stateWorld = current;
        }
    }

    private record Key(UUID player, UUID weapon) { }
    record Release(double startTick, float from) { }

    private static final class State {
        final SniperStatePayload payload;
        final double receivedTick;
        SniperPhase cancelledPhase;
        long cancelledStart = -1;
        Release release;
        String failure = "";
        double failureUntil;

        State(SniperStatePayload payload, double receivedTick) {
            this.payload = payload;
            this.receivedTick = receivedTick;
        }
    }
}
