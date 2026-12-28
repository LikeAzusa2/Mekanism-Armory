package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.AssistCone;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperActions;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import java.util.Map;
import java.util.WeakHashMap;
import mekanism.api.energy.IEnergyContainer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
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
 * {@code assist_speed} times the ticks spent aiming or charging. Shots in one tick share that allowance. The actual applied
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
 * If a scope closes without a successful shot, the aim prepayment is refunded exactly to the paying helmet container and no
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
        scope.previous = ACTIVE.put(player, scope);
        try {
            prepare(player, weapon, scope);
            return scope;
        } catch (RuntimeException | Error failure) {
            scope.close();
            throw failure;
        }
    }

    private static void prepare(ServerPlayer player, ItemStack weapon, ShotScope scope) {
        var installed = ArmoryOmegaModules.installed(player, Kind.FIRE_CONTROL_SERVO);
        if (installed == null || !installed.isEnabled() || !admissible(player, weapon)) return;
        OmegaModule module = installed.getCustomInstance();
        scope.helmet = player.getItemBySlot(EquipmentSlot.HEAD);
        if (!adsEligible(player, weapon) || !module.flag("aim_assist")) return;
        double speed = Math.clamp(module.number("assist_speed"), 0.0D, MAX_SPEED);
        if (speed <= 0.0D) return;
        AssistBudget allowance = budgetFor(player);
        // A launch borrows the time already spent aiming, without ever rotating the player's camera.
        // In particular, a charged sniper has tracked for 30 ticks before its one and only shot.
        int aimedTicks = weapon.getItem() instanceof MekaSniperItem
              ? SniperActions.chargeTicks(player) : player.getTicksUsingItem();
        double budget = Math.min(MAX_CONE, speed * Math.max(1, aimedTicks)) - allowance.spent;
        if (budget <= 0.0D) return;
        IEnergyContainer helmet = OmegaEnergy.energy(scope.helmet);
        if (helmet == null || helmet.getEnergy() <= 0L) return;
        Aim aim = bestAim(player, module);
        if (aim == null) return;
        double desired = aim.degrees();
        double applied = Math.min(desired, budget);
        if (applied <= 0.0D) {
            return;
        }
        long cost = ceilDegrees(applied);
        if (cost <= 0L || player.getItemBySlot(EquipmentSlot.HEAD) != scope.helmet
              || !OmegaEnergy.pay(player, EquipmentSlot.HEAD, cost, false)) {
            return;
        }
        scope.prepaidAim = cost;
        scope.appliedDegrees = applied;
        scope.payer = helmet;
        scope.allowance = allowance;
        allowance.spent += applied;
        //Rotate the server yaw/pitch toward the target by the applied fraction of the desired rotation.
        double fraction = applied / desired;
        double radians = Math.toRadians(desired);
        Vec3 direction = lookDirection(player).scale(Math.sin((1 - fraction) * radians))
              .add(aim.direction().scale(Math.sin(fraction * radians))).scale(1 / Math.sin(radians)).normalize();
        double yaw = Math.toDegrees(Math.atan2(direction.z, direction.x)) - 90;
        double pitch = -Math.toDegrees(Math.asin(Math.clamp(direction.y, -1D, 1D)));
        scope.applyRotation(yaw, pitch);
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
        // Launch callbacks can swap the helmet or disable the servo after the aim was sampled.
        if (!hasRecoil || scope.helmet == null || player.getItemBySlot(EquipmentSlot.HEAD) != scope.helmet) return;
        int percent = recoilPercent(player);
        if (percent <= 0) return;
        long cost = ENERGY_PER_RECOIL_PERCENT * percent;
        if (OmegaEnergy.pay(player, EquipmentSlot.HEAD, cost, false)) {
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
    private static Aim bestAim(ServerPlayer player, OmegaModule module) {
        ServerLevel level = player.serverLevel();
        int range = Math.clamp((int) module.number("assist_range"), 0, MAX_RANGE);
        double cone = Math.clamp(module.number("assist_cone"), 0.0D, MAX_CONE);
        if (range <= 0 || cone <= 0.0D) return null;
        var filters = OmegaTargeting.of(module);
        if (!filters.any()) return null;
        Vec3 eye = player.getEyePosition();
        Vec3 direction = lookDirection(player).normalize();
        AABB search = new AABB(eye, eye).inflate(range + 1.0D);
        double bestCosine = Math.cos(Math.toRadians(cone));
        Vec3 best = null;
        for (LivingEntity living : level.getEntitiesOfClass(LivingEntity.class, search)) {
            if (living == player || living.getBoundingBox().getSize() <= 0.0D) continue;
            AABB box = living.getBoundingBox();
            // Aim through the width of the body, not tangentially along its closest corner.
            // Preserve deliberate head/torso height when the reticle is already on the target.
            Vec3 center = box.getCenter();
            double depth = center.subtract(eye).dot(direction);
            if (depth <= 0 || depth > range + box.getSize()) continue;
            double inset = Math.min(0.06, box.getYsize() * 0.25);
            double y = Math.clamp(eye.y + direction.y * depth, box.minY + inset, box.maxY - inset);
            // Only probe alternate heights for a competitive but occluded point.
            for (int sample = 0; sample < 3; sample++) {
                Vec3 contact = switch (sample) {
                    case 0 -> new Vec3(center.x, y, center.z);
                    case 1 -> living.getEyePosition();
                    default -> center;
                };
                Vec3 delta = contact.subtract(eye);
                double d2 = delta.lengthSqr();
                if (!Double.isFinite(d2) || d2 < 1.0E-9D || d2 > range * range) break;
                Vec3 toward = delta.scale(1.0D / Math.sqrt(d2));
                double cosine = direction.dot(toward);
                if (cosine < bestCosine || best != null && cosine == bestCosine) {
                    if (sample == 0) break;
                    continue;
                }
                if (sample == 0 && (!filters.includes(living) || !QuantumJudgmentCombat.isLegalTarget(player, living))) break;
                if (!GunCollision.visibleContact(player, eye, contact)) continue;
                // Do not pull a shot off an already centered target.
                if (cosine >= 1.0D - 1.0E-14D) return null;
                bestCosine = cosine;
                best = toward;
                break;
            }
        }
        return best == null ? null : new Aim(best, Math.toDegrees(Math.acos(bestCosine)));
    }

    private static Vec3 lookDirection(ServerPlayer player) {
        //Use the exact stored angles for the angular budget; the native sine lookup is quantized.
        double yaw = Math.toRadians(player.getViewYRot(1));
        double pitch = Math.toRadians(player.getXRot());
        double horizontal = Math.cos(pitch);
        return new Vec3(-Math.sin(yaw) * horizontal, -Math.sin(pitch), Math.cos(yaw) * horizontal);
    }

    // Track usage, not the old speed setting. Live changes affect the next shot without
    // granting a fresh angular allowance in the same server tick.
    private static AssistBudget budgetFor(ServerPlayer player) {
        long now = now(player);
        AssistBudget budget = BUDGETS.get(player);
        if (budget == null || budget.tick != now) {
            budget = new AssistBudget(now);
            BUDGETS.put(player, budget);
        }
        return budget;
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
        private double spent;

        private AssistBudget(long tick) {
            this.tick = tick;
        }
    }

    private record Aim(Vec3 direction, double degrees) {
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
        private ShotScope previous;
        private IEnergyContainer payer;
        private ItemStack helmet;
        private AssistBudget allowance;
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
            if (player != null && ACTIVE.get(player) == this) {
                if (previous == null) ACTIVE.remove(player);
                else ACTIVE.put(player, previous);
            }
            if (!committed && prepaidAim > 0L && payer != null) {
                allowance.spent = Math.max(0.0D, allowance.spent - appliedDegrees);
                OmegaEnergy.refund(payer, prepaidAim);
            }
        }
    }
}
