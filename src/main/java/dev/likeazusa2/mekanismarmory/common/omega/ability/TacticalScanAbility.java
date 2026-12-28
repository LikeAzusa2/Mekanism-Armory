package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.network.OmegaNetwork;
import dev.likeazusa2.mekanismarmory.common.network.OmegaScanPayload;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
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
        return state == null ? List.of() : state.targets;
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
        var installed = ArmoryOmegaModules.installed(player, Kind.TACTICAL_ANALYSIS);
        if (installed == null || !installed.isEnabled() || !playable(player)) {
            // No per-player allocation or idle traffic for players without a working scanner.
            ScanState previous = STATES.get(player);
            if (previous != null) {
                invalidate(player, previous);
                if (now(player) - previous.lastAttempt >= SCAN_INTERVAL_TICKS) STATES.remove(player);
            }
            return List.of();
        }
        OmegaModule module = installed.getCustomInstance();
        long now = now(player);
        ScanState state = STATES.computeIfAbsent(player, ignored -> new ScanState());
        if (state.lastAttempt != Long.MIN_VALUE && now - state.lastAttempt < SCAN_INTERVAL_TICKS) {
            // Native modules are immutable. Changing settings must not keep obsolete HUD targets
            // or allow a second paid scan within the same interval.
            if (state.module != module) invalidate(player, state);
            return state.targets;
        }
        state.lastAttempt = now;
        state.module = module;
        var filters = OmegaTargeting.of(module);
        int range = (int) module.number("scan_range");
        if (range <= 0 || !filters.any() || OmegaEnergy.available(player, EquipmentSlot.HEAD, false) < ENERGY_PER_SCAN) {
            return invalidate(player, state);
        }
        List<OmegaAbilityTarget> found = collect(level, player, range, filters);
        if (found.isEmpty() || !OmegaEnergy.pay(player, EquipmentSlot.HEAD, ENERGY_PER_SCAN, false)) {
            return invalidate(player, state);
        }
        state.targets = List.copyOf(found);
        state.lastScan = now;
        OmegaNetwork.sendScan(player, OmegaScanPayload.of(state.targets, now));
        return state.targets;
    }

    private static List<OmegaAbilityTarget> invalidate(ServerPlayer player, ScanState state) {
        if (!state.targets.isEmpty()) {
            state.targets = List.of();
            state.lastScan = 0L;
            OmegaNetwork.sendScan(player, OmegaScanPayload.of(state.targets, 0L));
        }
        return state.targets;
    }

    public static void clear(ServerPlayer player) {
        if (player != null) STATES.remove(player);
    }

    static void clearAll() {
        STATES.clear();
    }

    private record Candidate(LivingEntity entity, Vec3 contact, double distanceSquared) {
        static final Comparator<Candidate> ORDER = Comparator.comparingDouble(Candidate::distanceSquared)
              .thenComparingInt(c -> c.entity.getId());
    }

    private static List<OmegaAbilityTarget> collect(ServerLevel level, ServerPlayer player, int range,
          OmegaTargeting filters) {
        Vec3 eye = player.getEyePosition();
        AABB search = new AABB(eye, eye).inflate(range + 1.0D);
        List<Candidate> candidates = new ArrayList<>();
        for (LivingEntity living : level.getEntitiesOfClass(LivingEntity.class, search)) {
            if (living == player || !filters.includes(living)) continue;
            AABB box = living.getBoundingBox();
            if (box.getSize() <= 0.0D) continue;
            Vec3 contact = OmegaTargeting.nearestPoint(box, eye);
            double distanceSquared = contact.distanceToSqr(eye);
            if (distanceSquared <= range * range) candidates.add(new Candidate(living, contact, distanceSquared));
        }
        if (candidates.isEmpty()) return List.of();
        // Order before tracing, but cap only *visible* results. A wall of hidden targets must
        // never crowd a more distant visible one off the HUD.
        candidates.sort(Candidate.ORDER);
        List<OmegaAbilityTarget> found = new ArrayList<>(Math.min(MAX_TARGETS, candidates.size()));
        for (Candidate candidate : candidates) {
            LivingEntity living = candidate.entity;
            if (QuantumJudgmentCombat.isLegalTarget(player, living)
                  && GunCollision.visibleContact(player, eye, candidate.contact)) {
                found.add(new OmegaAbilityTarget(living, living.getHealth(), living.getArmorValue(),
                      Math.sqrt(candidate.distanceSquared)));
                if (found.size() == MAX_TARGETS) break;
            }
        }
        return found;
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
        private OmegaModule module;
        private long lastAttempt = Long.MIN_VALUE;
        private long lastScan;
    }
}
