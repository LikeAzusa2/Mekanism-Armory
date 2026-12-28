package dev.likeazusa2.mekanismarmory.client.omega.input;

import dev.likeazusa2.mekanismarmory.common.network.OmegaAbilityFeedbackPayload;
import dev.likeazusa2.mekanismarmory.common.network.OmegaScanPayload;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import net.minecraft.client.Minecraft;

/**
 * Client-side display accessor of the Omega ability feedback: the Fire Control recoil/aim feedback and the Tactical
 * Analysis scan targets.
 *
 * <p>This class is a pure <em>display</em> state. It never changes the camera, the player rotation or the ordinary aim, and
 * it never sends anything to the server. It is fed exclusively by the two clientbound payloads
 * ({@link OmegaAbilityFeedbackPayload} and {@link OmegaScanPayload}) and is read by the HUD/recoil renderers that other
 * coordinators wire.
 *
 * <h2>Exact methods</h2>
 * <ul>
 *     <li>{@link #onFeedback(OmegaAbilityFeedbackPayload)} — stores the recoil impulse and the applied aim correction of one
 *     successful shot, stamped at the current client tick.</li>
 *     <li>{@link #onScan(OmegaScanPayload)} — replaces the current scan target list, stamped at the current client tick.</li>
 *     <li>{@link #recoil()} — the current decaying recoil impulse, {@code 0..1}, or {@code 0} when expired.</li>
 *     <li>{@link #aimDegrees()} — the applied aim correction of the last shot in degrees, or {@code 0} when expired.</li>
 *     <li>{@link #scanTargets()} — the current scan targets, nearest first, or an empty list when expired.</li>
 *     <li>{@link #scanGameTime()} — the game time of the last scan, or {@code 0} when none.</li>
 *     <li>{@link #tick()} — advances the client clock and expires stale feedback.</li>
 *     <li>{@link #reset()} — clears all state (call on logout/world change).</li>
 * </ul>
 *
 * <h2>Expiry</h2>
 * The recoil impulse decays linearly over {@value #RECOIL_TICKS} client ticks and then reads {@code 0}. The aim correction
 * expires after {@value #AIM_TICKS} client ticks. The scan targets expire after {@value #SCAN_TICKS} client ticks (one
 * second), so a disabled unit, an empty scan or a lost connection naturally clears the HUD instead of leaving a stale list.
 */
public final class OmegaAbilityClientState {

    /** Client ticks the recoil impulse decays over. */
    public static final int RECOIL_TICKS = 8;
    /** Client ticks the aim correction feedback stays valid. */
    public static final int AIM_TICKS = 8;
    /** Client ticks the scan targets stay valid before they expire. */
    public static final int SCAN_TICKS = 20;

    private static long clock;
    private static float recoilImpulse;
    private static long recoilStamp = Long.MIN_VALUE;
    private static float aimDegrees;
    private static long aimStamp = Long.MIN_VALUE;
    private static List<OmegaScanPayload.Entry> scanTargets = List.of();
    private static long scanStamp = Long.MIN_VALUE;
    private static long scanGameTime;
    private static final Map<UUID, PaidRecoil> PAID_RECOIL = new LinkedHashMap<>();
    private record PaidRecoil(float reduction, long tick) { }

    private OmegaAbilityClientState() {
    }

    /**
     * Stores the recoil impulse and applied aim correction of one successful shot.
     *
     * @param payload the finite feedback payload
     */
    public static void onFeedback(OmegaAbilityFeedbackPayload payload) {
        var player = Minecraft.getInstance().player;
        if (payload == null || player == null || player.getId() != payload.shooterId()) {
            return;
        }
        PAID_RECOIL.put(payload.shot(), new PaidRecoil(payload.recoilImpulse(), clock));
        while (PAID_RECOIL.size() > 32) PAID_RECOIL.remove(PAID_RECOIL.keySet().iterator().next());
        recoilImpulse = clamp(payload.recoilImpulse(), 0.0F, 1.0F);
        recoilStamp = clock;
        aimDegrees = clamp(payload.aimDegrees(), 0.0F, 360.0F);
        aimStamp = clock;
    }

    /** Consumed once by the matching accepted shot, never by a later unpaid shot. */
    public static float consumeRecoilScale(UUID shot) {
        PaidRecoil paid = PAID_RECOIL.remove(shot);
        return paid == null || clock - paid.tick() > 20 ? 1F : 1F - paid.reduction();
    }

    /**
     * Replaces the current scan target list.
     *
     * @param payload the bounded scan payload
     */
    public static void onScan(OmegaScanPayload payload) {
        if (payload == null) {
            return;
        }
        scanTargets = payload.targets();
        scanGameTime = payload.gameTime();
        scanStamp = clock;
    }

    /**
     * {@return the current decaying recoil impulse, {@code 0..1}, or {@code 0} when expired}
     */
    public static float recoil() {
        if (recoilStamp == Long.MIN_VALUE) {
            return 0.0F;
        }
        long age = clock - recoilStamp;
        if (age < 0L || age >= RECOIL_TICKS) {
            return 0.0F;
        }
        return Math.min(1.0F, recoilImpulse * (float) (1.0D - (double) age / RECOIL_TICKS));
    }

    /**
     * {@return the applied aim correction of the last shot in degrees, or {@code 0} when expired}
     */
    public static float aimDegrees() {
        if (aimStamp == Long.MIN_VALUE) {
            return 0.0F;
        }
        long age = clock - aimStamp;
        if (age < 0L || age >= AIM_TICKS) {
            return 0.0F;
        }
        return aimDegrees;
    }

    /**
     * {@return the current scan targets, nearest first, or an empty list when expired}
     */
    public static List<OmegaScanPayload.Entry> scanTargets() {
        if (scanStamp == Long.MIN_VALUE) {
            return List.of();
        }
        long age = clock - scanStamp;
        if (age < 0L || age >= SCAN_TICKS) {
            return List.of();
        }
        return !scanTargets.isEmpty() && ArmoryOmegaModules.flag(Minecraft.getInstance().player, Kind.TACTICAL_ANALYSIS, "scan_hud")
              ? scanTargets : List.of();
    }

    /**
     * {@return the game time of the last scan, or {@code 0} when none}
     */
    public static long scanGameTime() {
        return scanTargets().isEmpty() ? 0L : scanGameTime;
    }

    /**
     * {@return the current client clock used for expiry, in client ticks}
     */
    public static long clock() {
        return clock;
    }

    /**
     * Advances the client clock and expires stale feedback. Called once per client tick by the input subscriber.
     */
    public static void tick() {
        clock++;
        PAID_RECOIL.values().removeIf(paid -> clock - paid.tick() > 20);
        //Drop fully expired entries so a stale list is never retained in memory.
        if (recoilStamp != Long.MIN_VALUE && clock - recoilStamp >= RECOIL_TICKS) {
            recoilStamp = Long.MIN_VALUE;
            recoilImpulse = 0.0F;
        }
        if (aimStamp != Long.MIN_VALUE && clock - aimStamp >= AIM_TICKS) {
            aimStamp = Long.MIN_VALUE;
            aimDegrees = 0.0F;
        }
        if (scanStamp != Long.MIN_VALUE && clock - scanStamp >= SCAN_TICKS) {
            scanStamp = Long.MIN_VALUE;
            scanTargets = List.of();
            scanGameTime = 0L;
        }
    }

    /**
     * Clears every piece of state. Called on logout and world change so no feedback survives a session boundary.
     */
    public static void reset() {
        clock = 0L;
        PAID_RECOIL.clear();
        recoilImpulse = 0.0F;
        recoilStamp = Long.MIN_VALUE;
        aimDegrees = 0.0F;
        aimStamp = Long.MIN_VALUE;
        scanTargets = List.of();
        scanStamp = Long.MIN_VALUE;
        scanGameTime = 0L;
    }

    private static float clamp(float value, float min, float max) {
        if (!Float.isFinite(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
