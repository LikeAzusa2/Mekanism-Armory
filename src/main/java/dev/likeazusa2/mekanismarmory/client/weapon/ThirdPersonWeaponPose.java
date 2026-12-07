package dev.likeazusa2.mekanismarmory.client.weapon;

import org.joml.Quaternionf;
import org.joml.Quaterniond;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.world.entity.HumanoidArm;

/** Shoulder-locked third-person mounting, with the rendered head and torso following the barrel. */
public final class ThirdPersonWeaponPose {
    private static final Map<ModelPart, PartPose> ORIGINAL_POSES = new WeakHashMap<>();
    private static final Map<ModelPart, Vector3f> SHOULDER_SOCKETS = new WeakHashMap<>();
    private ThirdPersonWeaponPose() { }

    /** Restore weapon-owned pivots before vanilla animates this shared model again. */
    public static void restoreBody(PlayerModel<?> model) {
        for (ModelPart part : bodyParts(model)) {
            PartPose original = ORIGINAL_POSES.remove(part);
            if (original != null) part.loadPose(original);
            SHOULDER_SOCKETS.remove(part);
        }
    }

    /** Turn toward the sampled barrel before resolving the stock contact on the rotated shoulder. */
    public static void turnBody(PlayerModel<?> model, Vector3f forward, HumanoidArm main) {
        float yaw = stanceYaw(forward, main);
        Quaternionf turn = new Quaternionf().rotationY(yaw);
        for (ModelPart part : bodyParts(model)) ORIGINAL_POSES.putIfAbsent(part, part.storePose());
        for (ModelPart part : new ModelPart[]{model.body, model.jacket, model.rightLeg, model.leftLeg, model.rightPants, model.leftPants}) {
            turnPivot(part, turn);
            Vector3f angles = turnedAngles(yaw, part.xRot, part.yRot, part.zRot);
            part.xRot = angles.x; part.yRot = angles.y; part.zRot = angles.z;
        }
        // Arms are solved again against the shoulder-mounted grips after the torso turn.
        for (ModelPart part : new ModelPart[]{model.rightArm, model.leftArm, model.rightSleeve, model.leftSleeve}) {
            turnPivot(part, turn);
            SHOULDER_SOCKETS.put(part, new Vector3f(part.x / 16F, part.y / 16F, part.z / 16F));
        }
    }

    static float stanceYaw(Vector3f forward, HumanoidArm main) {
        // Advance the support shoulder in a normal two-handed stance. The gun remains
        // aimed exactly as before; its horizontal chest angle is 60/120 degrees.
        return headAngles(forward).y + (main == HumanoidArm.RIGHT ? 1 : -1) * (float) Math.toRadians(30);
    }

    public static Vector3f shoulderPivot(PlayerModel<?> model, HumanoidArm side) {
        ModelPart part = side == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
        Vector3f socket = SHOULDER_SOCKETS.get(part);
        return socket == null ? new Vector3f(part.x / 16F, part.y / 16F, part.z / 16F) : new Vector3f(socket);
    }

    /** ModelPart uses Rz * Ry * Rx. Keep the original pose, including at the +/-90 degree Euler singularity. */
    static Vector3f turnedAngles(float yaw, float x, float y, float z) {
        Quaterniond q = new Quaterniond().rotationY(yaw).mul(new Quaterniond().rotationZYX(z, y, x));
        double r00 = 1 - 2 * (q.y * q.y + q.z * q.z), r10 = 2 * (q.x * q.y + q.w * q.z);
        double r20 = 2 * (q.x * q.z - q.w * q.y), cosY = Math.hypot(r00, r10);
        double pitch = cosY > 1E-7 ? Math.atan2(2 * (q.y * q.z + q.w * q.x), 1 - 2 * (q.x * q.x + q.y * q.y)) : 0;
        double roll = cosY > 1E-7 ? Math.atan2(r10, r00)
              : Math.atan2(-2 * (q.x * q.y - q.w * q.z), 1 - 2 * (q.x * q.x + q.z * q.z));
        return new Vector3f((float)pitch, (float)Math.atan2(-r20, cosY), (float)roll);
    }

    private static void turnPivot(ModelPart part, Quaternionf turn) {
        Vector3f position = turn.transform(new Vector3f(part.x, part.y, part.z));
        part.setPos(position.x, position.y, position.z);
    }

    private static ModelPart[] bodyParts(PlayerModel<?> model) {
        return new ModelPart[]{model.body, model.jacket, model.rightLeg, model.leftLeg, model.rightPants, model.leftPants,
              model.rightArm, model.leftArm, model.rightSleeve, model.leftSleeve};
    }

    public static Quaternionf rotation(float yaw, float pitch) {
        // Both authoring and the player model point forward along -Z; only their up axes differ.
        return new Quaternionf().rotationY(yaw).rotateX(pitch).rotateZ((float) Math.PI);
    }

    /** Front of the main shoulder, following crouching and the already applied horizontal torso turn. */
    public static Vector3f shoulderContact(PlayerModel<?> model, HumanoidArm side) {
        ModelPart torso = model.body;
        return new Quaternionf().rotationZYX(torso.zRot, torso.yRot, torso.xRot)
              .transform(new Vector3f(0, 0, -2F / 16F)).add(shoulderPivot(model, side));
    }

    /** Anchor the actual, possibly animated, butt-pad contact without changing orientation or scale. */
    public static Vector3f shoulderMount(Vector3f contact, Matrix4f orientation, Vector3f stockContact) {
        return new Vector3f(contact).sub(orientation.transformPosition(new Vector3f(stockContact)));
    }

    public static Vector3f headAngles(Vector3f forward) {
        return new Vector3f((float) Math.atan2(forward.y, Math.hypot(forward.x, forward.z)),
              (float) Math.atan2(-forward.x, -forward.z), 0);
    }

    public static void followBarrel(PlayerModel<?> model, Vector3f forward) {
        Vector3f angles = headAngles(forward);
        model.head.xRot = model.hat.xRot = angles.x;
        model.head.yRot = model.hat.yRot = angles.y;
        model.head.zRot = model.hat.zRot = 0;
    }
}
