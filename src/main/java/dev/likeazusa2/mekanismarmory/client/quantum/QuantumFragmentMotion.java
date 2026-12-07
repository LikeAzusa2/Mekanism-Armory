package dev.likeazusa2.mekanismarmory.client.quantum;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

/**
 * Client-side rigid motion for one half of a quantum cut. Mesh points are local to the fragment, the mesh
 * centroid is the fixed rotation pivot and the world position tracks that pivot.
 *
 * <p>The fragment falls under gravity with drag and restitution, bounces off walls and floors and settles.
 * Block interaction is strictly read-only: it only queries collisions and never mutates the level or spawns
 * entities, because these halves are visuals rather than extra item or damage sources.</p>
 */
final class QuantumFragmentMotion {
    private static final double GRAVITY = 0.04D;
    private static final double AIR_DRAG = 0.995D;
    private static final double RESTITUTION = 0.22D;
    private static final double FLOOR_FRICTION = 0.82D;
    private static final double SLASH_SPEED = 0.10D;
    private static final double SEPARATION_SPEED = 0.11D;
    private static final double UPWARD_SPEED = 0.235D;
    private static final double VERTICAL_SEPARATION_SPEED = 0.055D;
    private static final double LIFT_STEP = 0.05D;
    // Match voxel movement tolerance so a rotated box cannot start inside a block.
    private static final double EPSILON = 1.0E-7D;
    private static final double MIN_EXTENT = 0.02D;
    private static final double SLEEP_SPEED_SQR = 0.0016D;
    private static final float SLEEP_SPIN_SQR = 0.0016F;
    private static final int SETTLE_TICKS = 5;

    private final Vec3 pivot;
    private final AABB localBounds;

    private final Quaternionf orientation = new Quaternionf();
    private final Quaternionf previousOrientation = new Quaternionf();
    private final Quaternionf candidateOrientation = new Quaternionf();
    private final Quaternionf spinStep = new Quaternionf();
    private final Vector3f angularVelocity = new Vector3f();
    private final Vector3f corner = new Vector3f();

    private Vec3 previousPosition;
    private Vec3 position;
    private Vec3 velocity;
    private int contacts;
    private int quietContactTicks;
    private boolean settled;
    private boolean firstTick = true;

    QuantumFragmentMotion(Vec3 anchor, List<Vec3> meshPoints, Vec3 planeNormal, Vec3 swipe, int side) {
        Vec3 sum = Vec3.ZERO;
        for (Vec3 point : meshPoints) {
            sum = sum.add(point);
        }
        this.pivot = meshPoints.isEmpty() ? Vec3.ZERO : sum.scale(1.0D / meshPoints.size());

        double loX = Double.POSITIVE_INFINITY, loY = Double.POSITIVE_INFINITY, loZ = Double.POSITIVE_INFINITY;
        double hiX = Double.NEGATIVE_INFINITY, hiY = Double.NEGATIVE_INFINITY, hiZ = Double.NEGATIVE_INFINITY;
        for (Vec3 point : meshPoints) {
            loX = Math.min(loX, point.x - pivot.x);
            loY = Math.min(loY, point.y - pivot.y);
            loZ = Math.min(loZ, point.z - pivot.z);
            hiX = Math.max(hiX, point.x - pivot.x);
            hiY = Math.max(hiY, point.y - pivot.y);
            hiZ = Math.max(hiZ, point.z - pivot.z);
        }
        if (meshPoints.isEmpty()) {
            loX = hiX = loY = hiY = loZ = hiZ = 0.0D;
        }
        double midX = (loX + hiX) * 0.5D;
        double midY = (loY + hiY) * 0.5D;
        double midZ = (loZ + hiZ) * 0.5D;
        double halfX = Math.max((hiX - loX) * 0.5D, MIN_EXTENT * 0.5D);
        double halfY = Math.max((hiY - loY) * 0.5D, MIN_EXTENT * 0.5D);
        double halfZ = Math.max((hiZ - loZ) * 0.5D, MIN_EXTENT * 0.5D);
        this.localBounds = new AABB(midX - halfX, midY - halfY, midZ - halfZ,
                midX + halfX, midY + halfY, midZ + halfZ);

        int sign = side < 0 ? -1 : 1;
        Vec3 normal = planeNormal.lengthSqr() < 1.0E-8D
                ? new Vec3(0.0D, 1.0D, 0.0D)
                : planeNormal.normalize();

        Vec3 lateral = new Vec3(swipe.x, 0.0D, swipe.z);
        lateral = lateral.lengthSqr() < 1.0E-8D ? Vec3.ZERO : lateral.normalize().scale(SLASH_SPEED);
        // Even the lower fragment of a horizontal cut needs enough lift to start tumbling.
        this.velocity = new Vec3(
                lateral.x + normal.x * SEPARATION_SPEED * sign,
                UPWARD_SPEED + normal.y * VERTICAL_SEPARATION_SPEED * sign,
                lateral.z + normal.z * SEPARATION_SPEED * sign);
        this.previousPosition = this.position = anchor.add(pivot);

        Vec3 axis = swipe.cross(normal);
        if (axis.lengthSqr() < 1.0E-8D) {
            axis = normal.cross(new Vec3(0.0D, 1.0D, 0.0D));
        }
        if (axis.lengthSqr() < 1.0E-8D) {
            axis = new Vec3(1.0D, 0.0D, 0.0D);
        }
        Vec3 spinAxis = axis.normalize();
        double spin = 0.16D * sign;
        this.angularVelocity.set((float) (spinAxis.x * spin), (float) (spinAxis.y * spin),
                (float) (spinAxis.z * spin));
    }

    void tick(ClientLevel level) {
        if (settled) {
            return;
        }
        previousPosition = position;
        previousOrientation.set(orientation);
        if (firstTick) {
            firstTick = false;
            liftFromGround(level);
        }

        velocity = velocity.scale(AIR_DRAG).subtract(0.0D, GRAVITY, 0.0D);
        angularVelocity.mul(0.985F);
        boolean floorContact = move(level);
        rotate(level);
        boolean quiet = velocity.lengthSqr() < SLEEP_SPEED_SQR
                && angularVelocity.lengthSquared() < SLEEP_SPIN_SQR;
        if (floorContact && quiet) {
            if (++quietContactTicks >= SETTLE_TICKS) {
                settled = true;
                velocity = Vec3.ZERO;
                angularVelocity.set(0.0F, 0.0F, 0.0F);
                previousPosition = position;
                previousOrientation.set(orientation);
            }
        } else {
            quietContactTicks = 0;
        }
    }

    Vec3 pivot() {
        return pivot;
    }

    Vec3 position(float partialTick) {
        return previousPosition.lerp(position, partialTick);
    }

    Quaternionf rotation(float partialTick) {
        return new Quaternionf(previousOrientation).slerp(orientation, partialTick);
    }

    AABB bounds() {
        return boundsAt(orientation);
    }

    boolean settled() {
        return settled;
    }

    int contacts() {
        return contacts;
    }

    private void liftFromGround(ClientLevel level) {
        AABB box = bounds();
        if (!hasCollision(level, box.deflate(EPSILON))) return;
        // Animated feet can start slightly inside a block. Check headroom throughout the correction.
        for (int step = 1; step <= 5; step++) {
            double lift = step * LIFT_STEP;
            AABB headroom = new AABB(box.minX, box.maxY, box.minZ, box.maxX, box.maxY + lift, box.maxZ);
            if (hasCollision(level, headroom.deflate(EPSILON))) return;
            if (!hasCollision(level, box.move(0, lift, 0).deflate(EPSILON))) {
                position = position.add(0, lift, 0);
                previousPosition = position;
                return;
            }
        }
    }

    private void rotate(ClientLevel level) {
        float speed = angularVelocity.length();
        if (speed < 1.0E-4F) {
            return;
        }
        spinStep.rotationAxis(speed, angularVelocity.x / speed, angularVelocity.y / speed,
                angularVelocity.z / speed);
        candidateOrientation.set(orientation).premul(spinStep).normalize();
        if (hasCollision(level, boundsAt(candidateOrientation).deflate(EPSILON))) {
            angularVelocity.mul(0.35F);
        } else {
            orientation.set(candidateOrientation);
        }
    }

    private boolean move(ClientLevel level) {
        Vec3 clipped = Entity.collideBoundingBox(null, velocity, bounds(), level, List.of());
        boolean floor = velocity.y < 0.0D && clipped.y > velocity.y + 1.0E-7D;
        boolean ceiling = velocity.y > 0.0D && clipped.y < velocity.y - 1.0E-7D;
        double vx = velocity.x, vy = velocity.y, vz = velocity.z;
        boolean wallX = Math.abs(clipped.x - vx) > 1.0E-7D;
        boolean wallZ = Math.abs(clipped.z - vz) > 1.0E-7D;
        if (floor || ceiling || wallX || wallZ) contacts++;
        if (wallX) vx = Math.abs(vx) > 0.025 ? -vx * 0.24 : 0;
        if (wallZ) vz = Math.abs(vz) > 0.025 ? -vz * 0.24 : 0;
        if (wallX || wallZ) angularVelocity.mul(0.65F);
        if (floor) {
            double impact = -vy;
            vy = impact > 0.08D ? impact * RESTITUTION : 0.0D;
            vx *= FLOOR_FRICTION;
            vz *= FLOOR_FRICTION;
            angularVelocity.mul(0.75F);
        } else if (ceiling) {
            vy = 0.0D;
        }
        position = position.add(clipped);
        velocity = new Vec3(vx, vy, vz);
        return floor;
    }

    private AABB boundsAt(Quaternionf rotation) {
        double loX = Double.POSITIVE_INFINITY, loY = Double.POSITIVE_INFINITY, loZ = Double.POSITIVE_INFINITY;
        double hiX = Double.NEGATIVE_INFINITY, hiY = Double.NEGATIVE_INFINITY, hiZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 8; i++) {
            corner.set(
                    (float) ((i & 1) == 0 ? localBounds.minX : localBounds.maxX),
                    (float) ((i & 2) == 0 ? localBounds.minY : localBounds.maxY),
                    (float) ((i & 4) == 0 ? localBounds.minZ : localBounds.maxZ)).rotate(rotation);
            double x = corner.x + position.x;
            double y = corner.y + position.y;
            double z = corner.z + position.z;
            loX = Math.min(loX, x);
            loY = Math.min(loY, y);
            loZ = Math.min(loZ, z);
            hiX = Math.max(hiX, x);
            hiY = Math.max(hiY, y);
            hiZ = Math.max(hiZ, z);
        }
        return new AABB(loX, loY, loZ, hiX, hiY, hiZ);
    }

    private static boolean hasCollision(ClientLevel level, AABB box) {
        return level.getBlockCollisions(null, box).iterator().hasNext();
    }
}
