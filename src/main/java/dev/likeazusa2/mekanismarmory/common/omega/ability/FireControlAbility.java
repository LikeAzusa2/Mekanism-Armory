package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.AssistCone;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperActions;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Fire Control Servo: a paid, bounded aim correction and a paid recoil impulse for the Omega helmet wearer.
 *
 * <h2>Admissibility</h2>
 * The assist only ever runs on a server-valid aiming state: the exact main-hand weapon stack, a live non-spectator player
 * with no open menu and no reload in progress. For the rifle the native ADS use ({@link MekaRifleItem#use}) is the authority.
 * For the sniper the native charge phase is the authority: {@link SniperPhase#CHARGING}/{@link SniperPhase#CHARGED} is
 * admissible right before its authorised shot, while {@link SniperPhase#FIRE}, {@link SniperPhase#BOLT} and
 * {@link SniperPhase#RECOVERY} are not.
 *
 * <h2>Aim correction</h2>
 * {@link #beforeShot(ServerPlayer, ItemStack)} returns a {@link ShotScope} that temporarily rotates the server yaw/pitch
 * toward the best legal target within the configured range, cone and visibility. The rotation is bounded by the configured
 * {@code assist_speed} degrees per tick, and multiple shots in the same tick share that per-tick budget. The actual applied
 * angle is charged at {@value #ENERGY_PER_DEGREE} Joules per degree (rounded up). A shot with no target or no correction
 * pays nothing. The scope restores the exact previous yaw, pitch and interpolation rotations in {@link ShotScope#close()},
 * even on an exception, so no correction ever persists as a free camera or ordinary aim change.
 *
 * <h2>Recoil</h2>
 * {@link #afterSuccessfulShot(ServerPlayer, ItemStack)} marks the matching active scope as committed and pays the recoil
 * price {@code 2000 J * selected recoil percent} (for example 20% = 40 000 J) from the helmet's native energy container. The
 * recoil is only paid after a successful shot. Only aim assistance requires ADS; hipfire may still buy recoil reduction.
 *
 * <h2>Refund</h2>
 * If a scope closes without a successful shot, the aim prepayment is refunded exactly to the current helmet container and no
 * correction is left pending.
 */
public final class FireControlAbility {

    /** Energy price per actually applied aim degree, in Joules. */
    public static final long ENERGY_PER_DEGREE = 20_000L;
    /** Energy price per recoil percent point, in Joules. */
    public static final long ENERGY_PER_RECOIL_PERCENT = 2_000L;
    /** Maximum assist range clamp, in blocks. */
    private static final int MAX_RANGE = 64;
    /** Maximum assist cone clamp, in degrees. */
    private static final double MAX_CONE = AssistCone.DEGREES_7.number();
    /** Maximum assist speed clamp, in degrees per tick. */
    private static final double MAX_SPEED = 1.0D;

    private static final Map<ServerPlayer, AssistBudget> BUDGETS = new WeakHashMap<>();
    private static final Map<ServerPlayer, ShotScope> ACTIVE = new WeakHashMap<>();

    private FireControlAbility() {
    }

    /**
     * {@return the configured recoil percent (20/35/50), or {@code 0} when the helmet unit is missing or disabled}
     *
     * @param player shooting player
     */
    public static int recoilPercent(ServerPlayer player) {
        return (int) Math.round(ArmoryOmegaModules.number(player, Kind.FIRE_CONTROL_SERVO, "recoil_percent"));
    }

    /**
     * {@return the configured assist range in blocks clamped to the contract, or {@code 0} when disabled}
     *
     * @param player shooting player
     */
    public static int assistRange(ServerPlayer player) {
        int value = (int) Math.round(ArmoryOmegaModules.number(player, Kind.FIRE_CONTROL_SERVO, "assist_range"));
        return Math.max(0, Math.min(MAX_RANGE, value));
    }

    /**
     * {@return the configured assist cone half-angle in degrees clamped to the contract, or {@code 0} when disabled}
     *
     * @param player shooting player
     */
    public static double assistCone(ServerPlayer player) {
        double value = ArmoryOmegaModules.number(player, Kind.FIRE_CONTROL_SERVO, "assist_cone");
        return Math.max(0.0D, Math.min(MAX_CONE, value));
    }

    /**
     * {@return the configured assist speed in degrees per tick clamped to the contract, or {@code 0} when disabled}
     *
     * @param player shooting player
     */
    public static double assistSpeed(ServerPlayer player) {
        double value = ArmoryOmegaModules.number(player, Kind.FIRE_CONTROL_SERVO, "assist_speed");
        return Math.max(0.0D, Math.min(MAX_SPEED, value));
    }

    /**
     * {@return whether the aim assist mechanism is enabled for this player}
     *
     * @param player shooting player
     */
    public static boolean aimAssistEnabled(ServerPlayer player) {
        return ArmoryOmegaModules.flag(player, Kind.FIRE_CONTROL_SERVO, "aim_assist");
    }

    /**
     * {@return the last aim correction applied by this player's most recent shot, in degrees, or {@code 0}}
     *
     * @param player shooting player
     */
    public static double lastAimCorrection(ServerPlayer player) {
        ShotScope scope = player == null ? null : ACTIVE.get(player);
        return scope == null ? 0.0D : scope.appliedDegrees;
    }

    /**
     * Opens a shot scope that temporarily applies a bounded, paid aim correction.
     *
     * <p>This must be called only after the parent has validated the shot's resources and immediately before the projectile
     * is configured or the beam direction is sampled, because the existing {@code WeaponMuzzle} resolves the actual launch
     * direction from the current server rotation. The returned scope must be closed (try-with-resources) on every branch; its
     * {@link ShotScope#close()} restores the exact previous rotations and refunds the aim prepayment when the shot did not
     * succeed.
     *
     * @param player shooting player
     * @param weapon the exact main-hand weapon stack
     *
     * @return a scope that is always non-{@code null}; it does nothing when the assist is not admissible
     */
    public static ShotScope beforeShot(ServerPlayer player, ItemStack weapon) {
        ShotScope scope = new ShotScope(player, weapon);
        if (player == null || weapon == null) {
            return scope;
        }
        ACTIVE.put(player, scope);
        if (!admissible(player, weapon)) {
            return scope;
        }
        scope.adsEligible = adsEligible(player, weapon);
        scope.recoilPercent = recoilPercent(player);
        if (!scope.adsEligible || !aimAssistEnabled(player)) {
            return scope;
        }
        Aim aim = bestAim(player, weapon);
        if (aim == null) {
            return scope;
        }
        double budget = budgetFor(player);
        double desired = aim.degrees();
        double applied = Math.min(desired, budget);
        if (applied <= 0.0D) {
            return scope;
        }
        long cost = ceilDegrees(applied);
        if (cost <= 0L || !dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy.pay(player, EquipmentSlot.HEAD, cost, false)) {
            return scope;
        }
        scope.prepaidAim = cost;
        scope.appliedDegrees = applied;
        consumeBudget(player, applied);
        //Rotate the server yaw/pitch toward the target by the applied fraction of the desired rotation.
        double fraction = applied / desired;
        double radians = Math.toRadians(desired);
        Vec3 direction = lookDirection(player).scale(Math.sin((1 - fraction) * radians))
              .add(aim.direction().scale(Math.sin(fraction * radians))).scale(1 / Math.sin(radians)).normalize();
        double yaw = Math.toDegrees(Math.atan2(direction.z, direction.x)) - 90;
        double pitch = -Math.toDegrees(Math.asin(Math.clamp(direction.y, -1D, 1D)));
        scope.applyRotation(yaw, pitch);
        return scope;
    }

    /**
     * Marks the matching active scope as committed and pays the recoil price after a successful shot.
     *
     * <p>Called by the parent only on the success branch of a real shot. The recoil is paid from the helmet's native energy
     * container at {@code 2000 J * selected recoil percent}. A scope that is not the active one, or a player without the
     * helmet unit, pays nothing.
     *
     * @param player shooting player
     * @param weapon the exact main-hand weapon stack
     */
    public static void afterSuccessfulShot(ServerPlayer player, ItemStack weapon) {
        afterSuccessfulShot(player, weapon, null);
    }

    public static void afterSuccessfulShot(ServerPlayer player, ItemStack weapon, @Nullable java.util.UUID shot) {
        afterSuccessfulShot(player, weapon, shot, true);
    }

    public static void afterSuccessfulShot(ServerPlayer player, ItemStack weapon, @Nullable java.util.UUID shot, boolean hasRecoil) {
        if (player == null) {
            return;
        }
        ShotScope scope = ACTIVE.get(player);
        if (scope == null || scope.closed || scope.committed) {
            return;
        }
        if (weapon != null && scope.weapon != weapon) {
            //A success hook for a different stack than the scope was opened for never commits this scope.
            return;
        }
        scope.committed = true;
        int percent = scope.recoilPercent;
        if (!hasRecoil || percent <= 0) {
            return;
        }
        long cost = ENERGY_PER_RECOIL_PERCENT * percent;
        if (dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy.pay(player, EquipmentSlot.HEAD, cost, false)) {
            //Finite, cosmetic-only feedback: a recoil impulse scaled by the selected percent and the applied aim correction.
            //The client uses this only for the recoil renderer, never as a camera or ordinary aim correction.
            float impulse = Math.min(0.5F, percent / 100.0F);
            dev.likeazusa2.mekanismarmory.common.network.OmegaNetwork.sendFeedback(player, shot, impulse, (float) scope.appliedDegrees);
        }
    }

    /**
     * {@return the price of applying {@code degrees} of aim correction, rounded up to whole Joules}
     *
     * @param degrees applied correction in degrees
     */
    public static long ceilDegrees(double degrees) {
        if (!Double.isFinite(degrees) || degrees <= 0.0D) {
            return 0L;
        }
        return (long) Math.ceil(ENERGY_PER_DEGREE * degrees);
    }

    // ------------------------------------------------------------------ admissibility

    private static boolean admissible(ServerPlayer player, ItemStack weapon) {
        if (!playable(player)) {
            return false;
        }
        if (player.getMainHandItem() != weapon) {
            return false;
        }
        if (weapon.getItem() instanceof MekaRifleItem) {
            return !dev.likeazusa2.mekanismarmory.common.gun.GunActions.isReloading(player);
        }
        if (weapon.getItem() instanceof MekaSniperItem) {
            if (SniperActions.isReloading(player)) {
                return false;
            }
            SniperPhase phase = SniperActions.phase(player);
            //CHARGE is admissible right before the authorised shot; FIRE/BOLT/RECOVERY are not.
            return phase == SniperPhase.CHARGING || phase == SniperPhase.CHARGED;
        }
        return false;
    }

    private static boolean adsEligible(ServerPlayer player, ItemStack weapon) {
        if (weapon.getItem() instanceof MekaRifleItem) {
            return player.isUsingItem() && player.getUsedItemHand() == net.minecraft.world.InteractionHand.MAIN_HAND
                  && player.getUseItem().getItem() instanceof MekaRifleItem;
        }
        if (weapon.getItem() instanceof MekaSniperItem) {
            SniperPhase phase = SniperActions.phase(player);
            return phase == SniperPhase.CHARGING || phase == SniperPhase.CHARGED;
        }
        return false;
    }

    // ------------------------------------------------------------------ target selection

    @Nullable
    private static Aim bestAim(ServerPlayer player, ItemStack weapon) {
        if (!(player.level() instanceof ServerLevel level)) {
            return null;
        }
        int range = assistRange(player);
        double cone = assistCone(player);
        if (range <= 0 || cone <= 0.0D) {
            return null;
        }
        boolean players = ArmoryOmegaModules.flag(player, Kind.FIRE_CONTROL_SERVO, "target_players");
        boolean hostile = ArmoryOmegaModules.flag(player, Kind.FIRE_CONTROL_SERVO, "target_hostile");
        boolean neutral = ArmoryOmegaModules.flag(player, Kind.FIRE_CONTROL_SERVO, "target_neutral");
        boolean friendly = ArmoryOmegaModules.flag(player, Kind.FIRE_CONTROL_SERVO, "target_friendly");
        Vec3 eye = player.getEyePosition();
        Vec3 look = lookDirection(player);
        if (look.lengthSqr() < 1.0E-9D) {
            return null;
        }
        Vec3 direction = look.normalize();
        double cosCone = Math.cos(Math.toRadians(cone));
        double queryRadius = range + 1.0D;
        AABB search = new AABB(eye.x - queryRadius, eye.y - queryRadius, eye.z - queryRadius,
              eye.x + queryRadius, eye.y + queryRadius, eye.z + queryRadius);
        Aim best = null;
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
            Vec3 contact = nearestPoint(box, eye);
            double distance = contact.distanceTo(eye);
            if (!Double.isFinite(distance) || distance > range) {
                continue;
            }
            Vec3 toTarget = contact.subtract(eye);
            if (toTarget.lengthSqr() < 1.0E-9D) {
                continue;
            }
            double cosAngle = direction.dot(toTarget.normalize());
            if (cosAngle < cosCone) {
                continue;
            }
            if (!visible(level, player, eye, contact)) {
                continue;
            }
            Aim aim = Aim.toward(player, toTarget);
            if (aim == null) {
                continue;
            }
            if (best == null || aim.degrees() < best.degrees()) {
                best = aim;
            }
        }
        return best;
    }

    private static boolean allowed(QuantumJudgmentCombat.TargetCategory category, boolean hostile, boolean neutral,
          boolean friendly) {
        return switch (category) {
            case HOSTILE -> hostile;
            case NEUTRAL -> neutral;
            case FRIENDLY -> friendly;
        };
    }

    private static Vec3 lookDirection(ServerPlayer player) {
        //Use the exact stored angles for the angular budget; the native sine lookup is quantized.
        double yaw = Math.toRadians(player.getViewYRot(1));
        double pitch = Math.toRadians(player.getXRot());
        double horizontal = Math.cos(pitch);
        return new Vec3(-Math.sin(yaw) * horizontal, -Math.sin(pitch), Math.cos(yaw) * horizontal);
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

    // ------------------------------------------------------------------ per-tick budget

    private static double budgetFor(ServerPlayer player) {
        long now = now(player);
        AssistBudget budget = BUDGETS.get(player);
        if (budget == null || budget.tick != now) {
            budget = new AssistBudget(now, assistSpeed(player));
            BUDGETS.put(player, budget);
        }
        return budget.remaining;
    }

    private static void consumeBudget(ServerPlayer player, double degrees) {
        AssistBudget budget = BUDGETS.get(player);
        if (budget != null) {
            budget.remaining = Math.max(0.0D, budget.remaining - degrees);
        }
    }

    private static boolean playable(ServerPlayer player) {
        return player.isAlive() && !player.isDeadOrDying() && !player.isRemoved() && player.isAddedToLevel()
              && !player.isSpectator() && player.containerMenu == player.inventoryMenu;
    }

    private static long now(ServerPlayer player) {
        return player.serverLevel().getServer().overworld().getGameTime();
    }

    private static final class AssistBudget {

        private final long tick;
        private double remaining;

        private AssistBudget(long tick, double remaining) {
            this.tick = tick;
            this.remaining = remaining;
        }
    }

    /** A desired rotation toward one target, expressed as yaw/pitch deltas and the total angular distance. */
    private record Aim(Vec3 direction, double degrees) {

        @Nullable
        static Aim toward(ServerPlayer player, Vec3 toTarget) {
            Vec3 direction = toTarget.normalize();
            double degrees = Math.toDegrees(Math.acos(Math.clamp(lookDirection(player).dot(direction), -1D, 1D)));
            if (!Double.isFinite(degrees) || degrees <= 0.0D) {
                return null;
            }
            return new Aim(direction, degrees);
        }
    }

    /**
     * A single shot's aim scope. It temporarily rotates the server yaw/pitch, and restores the exact previous rotations in
     * {@link #close()} even on an exception. A scope that never committed refunds the aim prepayment exactly.
     */
    public static final class ShotScope implements AutoCloseable {

        private final ServerPlayer player;
        private final ItemStack weapon;
        private final float savedYaw;
        private final float savedPitch;
        private final float savedYawO;
        private final float savedPitchO;
        private final float savedHeadYaw;
        private final float savedHeadYawO;
        private boolean rotated;
        private boolean committed;
        private boolean closed;
        private boolean adsEligible;
        private int recoilPercent;
        private long prepaidAim;
        private double appliedDegrees;

        private ShotScope(ServerPlayer player, ItemStack weapon) {
            this.player = player;
            this.weapon = weapon;
            if (player != null) {
                this.savedYaw = player.getYRot();
                this.savedPitch = player.getXRot();
                this.savedYawO = player.yRotO;
                this.savedPitchO = player.xRotO;
                this.savedHeadYaw = player.getYHeadRot();
                this.savedHeadYawO = player.yHeadRotO;
            } else {
                this.savedYaw = 0.0F;
                this.savedPitch = 0.0F;
                this.savedYawO = 0.0F;
                this.savedPitchO = 0.0F;
                this.savedHeadYaw = 0.0F;
                this.savedHeadYawO = 0.0F;
            }
        }

        private void applyRotation(double yaw, double pitch) {
            if (player == null) {
                return;
            }
            float newYaw = (float) yaw;
            float newPitch = net.minecraft.util.Mth.clamp((float) pitch, -90.0F, 90.0F);
            //The previous rotations are set to the new values too, so getViewVector(1) (partial = 1) resolves the assisted
            //direction and no interpolation lag is introduced into the launch vector.
            player.setYRot(newYaw);
            player.setXRot(newPitch);
            player.yRotO = newYaw;
            player.xRotO = newPitch;
            player.setYHeadRot(newYaw);
            player.yHeadRotO = newYaw;
            rotated = true;
        }

        /** {@return whether this scope actually rotated the server aim} */
        public boolean rotated() {
            return rotated;
        }

        /** {@return the aim correction applied by this scope, in degrees} */
        public double appliedDegrees() {
            return appliedDegrees;
        }

        /** {@return whether the matching shot succeeded and committed this scope} */
        public boolean committed() {
            return committed;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (player != null && rotated) {
                //Restore the exact previous rotations in every branch, including an exception path.
                player.setYRot(savedYaw);
                player.setXRot(savedPitch);
                player.yRotO = savedYawO;
                player.xRotO = savedPitchO;
                player.setYHeadRot(savedHeadYaw);
                player.yHeadRotO = savedHeadYawO;
            }
            if (!committed && prepaidAim > 0L && player != null) {
                //No successful shot: refund the aim prepayment exactly to the current helmet container.
                refundAim(player, prepaidAim);
                AssistBudget budget = BUDGETS.get(player);
                if (budget != null && budget.tick == now(player)) {
                    budget.remaining = Math.min(assistSpeed(player), budget.remaining + appliedDegrees);
                }
            }
            if (player != null && ACTIVE.get(player) == this) {
                ACTIVE.remove(player);
            }
        }

        private static void refundAim(ServerPlayer player, long amount) {
            mekanism.api.energy.IEnergyContainer container =
                  mekanism.common.util.StorageUtils.getEnergyContainer(player.getItemBySlot(EquipmentSlot.HEAD), 0);
            if (container == null) {
                return;
            }
            long stored = container.getEnergy();
            long room = Math.max(0L, container.getMaxEnergy() - stored);
            container.setEnergy(stored + Math.min(amount, room));
        }
    }
}
