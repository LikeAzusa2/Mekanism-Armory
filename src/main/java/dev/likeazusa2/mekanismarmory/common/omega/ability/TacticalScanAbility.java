package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Tactical Analysis: a periodic, server-authoritative scan of real, visible targets around the wearer of the Omega helmet.
 *
 * <h2>Targets</h2>
 * The scan reuses the shared legality and classification rules of {@link QuantumJudgmentCombat} ({@code classify} and
 * {@code isLegalTarget}), so allies, tamed pets, team members, protected players and PvP rules are honoured exactly like the
 * Quantum Judgment verdict. The separate {@code target_players} toggle controls players independently of mob categories.
 * Every candidate must be really visible (a clear line of sight from the eye to the nearest hitbox point) and within
 * the configured {@code scan_range}. The list is bounded and sorted nearest first.
 *
 * <h2>Cost</h2>
 * A scan costs {@value #ENERGY_PER_SCAN} Joules, charged from the helmet's native energy container only when the scan really
 * produces at least one displayable target. A disabled unit, an empty result or an unaffordable scan pays nothing and clears
 * the stale HUD state instead of keeping an old list.
 */
public final class TacticalScanAbility {

    /** Energy price of one scan that displays at least one target, in Joules. */
    public static final long ENERGY_PER_SCAN = 50_000L;
    /** Scan interval in ticks. */
    public static final int SCAN_INTERVAL_TICKS = 5;
    /** Maximum number of targets kept in one scan. */
    public static final int MAX_TARGETS = 16;

    private static final Map<ServerPlayer, ScanState> STATES = new WeakHashMap<>();

    private TacticalScanAbility() {
    }

    /**
     * {@return the configured scan range in blocks, or {@code 0} when the helmet's unit is missing or disabled}
     *
     * @param player scanning player
     */
    public static int range(ServerPlayer player) {
        return (int) Math.round(ArmoryOmegaModules.number(player, Kind.TACTICAL_ANALYSIS, "scan_range"));
    }

    /**
     * {@return the last successful scan targets of this player, nearest first, or an empty list}
     *
     * @param player scanning player
     */
    public static List<OmegaAbilityTarget> targets(ServerPlayer player) {
        ScanState state = player == null ? null : STATES.get(player);
        return state == null ? List.of() : List.copyOf(state.targets);
    }

    /**
     * {@return the game time of the last successful scan, or {@code 0} when the player never scanned}
     *
     * @param player scanning player
     */
    public static long lastScanTime(ServerPlayer player) {
        ScanState state = player == null ? null : STATES.get(player);
        return state == null ? 0L : state.lastScan;
    }

    /**
     * Runs one scan if the interval elapsed, and returns the current target list.
     *
     * <p>This is the public testable entry point. It is called every tick by the server driver but only performs a real scan
     * every {@value #SCAN_INTERVAL_TICKS} ticks. A disabled unit, an empty result or an unaffordable scan clears the state
     * and pays nothing.
     *
     * @param player scanning player
     *
     * @return the current scan targets (empty when nothing is displayable)
     */
    public static List<OmegaAbilityTarget> scan(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return List.of();
        }
        long now = now(player);
        ScanState state = STATES.computeIfAbsent(player, ignored -> new ScanState());
        if (state.lastAttempt != Long.MIN_VALUE && now - state.lastAttempt < SCAN_INTERVAL_TICKS) {
            return List.copyOf(state.targets);
        }
        state.lastAttempt = now;
        int range = range(player);
        if (range <= 0 || !playable(player)) {
            clear(state);
            sync(player, state, now);
            return List.of();
        }
        List<OmegaAbilityTarget> found = collect(level, player, range);
        if (found.isEmpty()) {
            clear(state);
            sync(player, state, now);
            return List.of();
        }
        if (!dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy.pay(player, EquipmentSlot.HEAD, ENERGY_PER_SCAN, false)) {
            //An unaffordable scan shows nothing and pays nothing; the old list is dropped rather than kept stale.
            clear(state);
            sync(player, state, now);
            return List.of();
        }
        state.targets = found;
        state.lastScan = now;
        sync(player, state, now);
        return List.copyOf(found);
    }

    /**
     * Pushes the current scan state to the client display accessor. A player without a live connection is skipped, so a
     * GameTest calling {@link #scan(ServerPlayer)} is unaffected.
     */
    private static void sync(ServerPlayer player, ScanState state, long now) {
        dev.likeazusa2.mekanismarmory.common.network.OmegaNetwork.sendScan(player,
              dev.likeazusa2.mekanismarmory.common.network.OmegaScanPayload.of(state.targets, state.targets.isEmpty() ? 0L : now));
    }

    /**
     * Drops the scan state of this player (disabled unit, logout, death, dimension change).
     *
     * @param player player to clear
     */
    public static void clear(ServerPlayer player) {
        if (player != null) {
            STATES.remove(player);
        }
    }

    private static void clear(ScanState state) {
        state.targets = List.of();
        state.lastScan = 0L;
    }

    private static List<OmegaAbilityTarget> collect(ServerLevel level, ServerPlayer player, int range) {
        boolean players = ArmoryOmegaModules.flag(player, Kind.TACTICAL_ANALYSIS, "target_players");
        boolean hostile = ArmoryOmegaModules.flag(player, Kind.TACTICAL_ANALYSIS, "target_hostile");
        boolean neutral = ArmoryOmegaModules.flag(player, Kind.TACTICAL_ANALYSIS, "target_neutral");
        boolean friendly = ArmoryOmegaModules.flag(player, Kind.TACTICAL_ANALYSIS, "target_friendly");
        Vec3 eye = player.getEyePosition();
        double queryRadius = range + 1.0D;
        AABB search = new AABB(eye.x - queryRadius, eye.y - queryRadius, eye.z - queryRadius,
              eye.x + queryRadius, eye.y + queryRadius, eye.z + queryRadius);
        List<OmegaAbilityTarget> found = new ArrayList<>();
        for (Entity candidate : level.getEntities(player, search, entity -> entity instanceof LivingEntity)) {
            if (!(candidate instanceof LivingEntity living) || living == player) {
                continue;
            }
            if (!QuantumJudgmentCombat.isLegalTarget(player, living)) {
                continue;
            }
            QuantumJudgmentCombat.TargetCategory category = QuantumJudgmentCombat.classify(living);
            if (living instanceof Player ? !players : !allowed(category, hostile, neutral, friendly)) {
                continue;
            }
            AABB box = living.getBoundingBox();
            if (box.getSize() <= 0.0D) {
                continue;
            }
            double distance = nearestPoint(box, eye).distanceTo(eye);
            if (!Double.isFinite(distance) || distance > range) {
                continue;
            }
            Vec3 contact = nearestPoint(box, eye);
            if (!visible(level, player, eye, contact)) {
                continue;
            }
            found.add(new OmegaAbilityTarget(living, living.getHealth(), living.getArmorValue(), distance));
        }
        found.sort(Comparator.comparingDouble(OmegaAbilityTarget::distance).thenComparingInt(OmegaAbilityTarget::id));
        if (found.size() > MAX_TARGETS) {
            return new ArrayList<>(found.subList(0, MAX_TARGETS));
        }
        return found;
    }

    private static boolean allowed(QuantumJudgmentCombat.TargetCategory category, boolean hostile, boolean neutral,
          boolean friendly) {
        return switch (category) {
            case HOSTILE -> hostile;
            case NEUTRAL -> neutral;
            case FRIENDLY -> friendly;
        };
    }

    private static Vec3 nearestPoint(AABB box, Vec3 point) {
        return new Vec3(clamp(point.x, box.minX, box.maxX), clamp(point.y, box.minY, box.maxY),
              clamp(point.z, box.minZ, box.maxZ));
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    private static boolean visible(ServerLevel level, ServerPlayer player, Vec3 eye, Vec3 contact) {
        if (eye.distanceToSqr(contact) <= 1.0E-9D) {
            return true;
        }
        BlockHitResult hit = level.clip(new ClipContext(eye, contact, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
              player));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(contact) <= 1.0E-6D;
    }

    private static boolean playable(ServerPlayer player) {
        return player.isAlive() && !player.isDeadOrDying() && !player.isRemoved() && player.isAddedToLevel()
              && !player.isSpectator();
    }

    private static long now(ServerPlayer player) {
        return player.serverLevel().getServer().overworld().getGameTime();
    }

    private static final class ScanState {

        private List<OmegaAbilityTarget> targets = List.of();
        private long lastAttempt = Long.MIN_VALUE;
        private long lastScan;
    }
}
