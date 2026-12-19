package dev.likeazusa2.mekanismarmory.common.weapon;

import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Model-derived muzzle anchors and server-owned launch geometry. No client supplies a firing position or aim. */
public final class WeaponMuzzle {
    public enum Kind { RIFLE, SNIPER, PISTOL }

    public static final Vec3 PISTOL_ANCHOR = new Vec3(0, 2.69 / 16, -9.59 / 16);
    public static final float PISTOL_SCALE = .64F;
    public static final Vec3 RIFLE_ANCHOR = new Vec3(0, 2.7 / 16, -25.125 / 16);
    public static final Vec3 SNIPER_ANCHOR = new Vec3(0, 2.7 / 16, -24.65 / 16);
    /** Initial model-bound tracer section; anonymous world particles must not compete with the hand projection. */
    public static final double VISUAL_JOIN_DISTANCE = 4;
    private static final double CLEARANCE = .002;

    private WeaponMuzzle() { }

    public static Vec3 anchor(Kind kind) {
        return switch (kind) {
            case RIFLE -> RIFLE_ANCHOR;
            case SNIPER -> SNIPER_ANCHOR;
            case PISTOL -> PISTOL_ANCHOR;
        };
    }

    /** Settled view-model reference; each client binds visual emission to its actual animated model separately. */
    public static Vec3 viewOffset(Kind kind, HumanoidArm arm, boolean aiming) {
        float side = arm == HumanoidArm.RIGHT ? 1 : -1;
        Vec3 point = anchor(kind);
        if (kind == Kind.PISTOL) {
            return point.scale(PISTOL_SCALE).add(pistolOffset(side, aiming ? 1 : 0));
        }
        if (kind == Kind.RIFLE) {
            return point.scale(.68).add(aiming ? 0 : side * .26,
                  aiming ? -5.8 / 16 * .68 : -.40, aiming ? -.65 : -.58);
        }
        Matrix4f fixed = new Matrix4f().translation(0, .06875F, -.15625F).rotateX((float) Math.toRadians(-1));
        Vector3f muzzle = fixed.transformPosition(new Vector3f((float) point.x, (float) point.y, (float) point.z));
        Matrix4f mount = new Matrix4f();
        if (aiming) {
            Vector3f eye = fixed.transformPosition(new Vector3f(0, 7.15F / 16, 1.55F / 16));
            Matrix4f rotation = new Matrix4f().rotateX((float) Math.toRadians(1));
            rotation.transformDirection(eye.mul(.72F));
            mount.translation(-eye.x, -eye.y, -.40F - eye.z).mul(rotation);
        } else {
            mount.translation(side * .29F, -.43F, -.92F);
        }
        mount.scale(side * .72F, .72F, .72F).transformPosition(muzzle);
        return new Vec3(muzzle.x, muzzle.y, muzzle.z);
    }

    public static Vec3 pistolOffset(float side, float scan) {
        return new Vec3(side * (.255 - .042 * scan), -.335 + .026 * scan, -.72 - .034 * scan);
    }

    public static Vec3 nominal(Player player, Kind kind, float partialTick) {
        boolean aiming = player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND;
        Vec3 offset = viewOffset(kind, player.getMainArm(), aiming);
        Vec3 forward = player.getViewVector(partialTick).normalize();
        double yaw = Math.toRadians(player.getViewYRot(partialTick));
        Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 up = right.cross(forward).normalize();
        return player.getEyePosition(partialTick).add(right.scale(offset.x)).add(up.scale(offset.y)).add(forward.scale(-offset.z));
    }

    /** The barrel cannot bypass a wall, an entity, or an unloaded boundary between the eye and its tip. */
    public static Launch resolve(Player player, Kind kind, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1).normalize();
        Vec3 muzzle = nominal(player, kind, 1);
        HitResult guard = GunCollision.trace(player.level(), eye, muzzle, player, 0);
        Vec3 segment = muzzle.subtract(eye);
        if (guard.getType() != HitResult.Type.MISS || guard.getLocation().distanceToSqr(muzzle) > 1E-8) {
            Vec3 direction = segment.normalize();
            Vec3 origin = guard.getLocation().subtract(direction.scale(Math.min(CLEARANCE, eye.distanceTo(guard.getLocation()))));
            return new Launch(origin, direction, guard.getLocation(), true);
        }
        HitResult sight = GunCollision.trace(player.level(), eye, eye.add(look.scale(range)), player, GunCollision.DEFAULT_INFLATION);
        // Converge on the crosshair without snapping sideways/backwards at a point-blank target inside the barrel length.
        double convergence = Math.min(range, Math.max(8, eye.distanceTo(sight.getLocation())));
        Vec3 aim = eye.add(look.scale(convergence));
        Vec3 direction = aim.subtract(muzzle).normalize();
        return new Launch(muzzle, direction, aim, false);
    }

    public record Launch(Vec3 origin, Vec3 direction, Vec3 aim, boolean obstructed) { }
}
