package dev.likeazusa2.mekanismarmory.client.weapon;

import org.joml.Quaternionf;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import net.minecraft.world.entity.HumanoidArm;

/** Shoulder contact, unrestricted pitch, and independent reconstruction of the rendered head axis. */
public final class WeaponPoseDeterministicTest {
    private static int assertions;
    public static void main(String[] args) {
        WeaponMuzzleDeterministicTest.run();
        dev.likeazusa2.mekanismarmory.client.gun.RifleAimTransitionTest.run();
        dev.likeazusa2.mekanismarmory.client.sniper.SniperArmPoseDeterministicTest.run();
        dev.likeazusa2.mekanismarmory.client.sniper.SniperModelContractTest.run();
        for (HumanoidArm hand : HumanoidArm.values())
            for (float yaw : new float[]{-3.14F,-1.57F,0,1.57F,3.14F})
                for (float pitch : new float[]{-1.57F,0,1.57F}) {
                    Vector3f forward = ThirdPersonWeaponPose.rotation(yaw,pitch).transform(new Vector3f(0,0,-1));
                    float stance = ThirdPersonWeaponPose.stanceYaw(forward,hand);
                    float delta = stance - ThirdPersonWeaponPose.headAngles(forward).y;
                    float chestAngle = 90 - (float)Math.toDegrees(delta);
                    check(chestAngle > 50 && chestAngle < 130, "Support shoulder stance respects the strict horizontal chest angle");
                    check(Math.abs(Math.abs(delta) - (float)Math.toRadians(30)) < 1E-6F,
                          "Support shoulder advances consistently without restricting pitch");
                }
        for (float side : new float[]{-1, 1}) for (float yaw : new float[]{-2, -.65F, 0, .65F, 2})
            for (float pitch : new float[]{-(float)Math.PI / 2, -1.5F, -.5F, 0, .5F, 1.5F, (float)Math.PI / 2}) {
                Quaternionf rotation = ThirdPersonWeaponPose.rotation(yaw, pitch);
                for (float kick : new float[]{0, .0610865F}) {
                    Vector3f barrel = rotation.transform(new Vector3f(0, (float) Math.sin(kick), -(float) Math.cos(kick)));
                    Vector3f saved = new Vector3f(barrel);
                    Vector3f head = ThirdPersonWeaponPose.headAngles(barrel);
                    Vector3f forward = new Vector3f(-(float) (Math.sin(head.y) * Math.cos(head.x)),
                          (float) Math.sin(head.x), -(float) (Math.cos(head.y) * Math.cos(head.x)));
                    check(forward.distance(barrel) < 1E-5F, "Head faces the actual kicked barrel, including steep pitches");
                    check(head.z == 0, "Head remains upright");
                    check(saved.equals(barrel), "Reading head angles cannot mutate the cached gun axis");
                }
                for (float shoulderZ : new float[]{0, .25F}) {
                    Vector3f contact = new Vector3f(-side * 5F / 16F, .125F, shoulderZ - .125F);
                    Vector3f savedContact = new Vector3f(contact);
                    for (boolean sniper : new boolean[]{false, true}) {
                        Vector3f stock = sniper ? new Vector3f(0, 1.55F / 16F, 12.23F / 16F) : new Vector3f(0, .10875F, .759375F);
                        // Include a translated/rotated action sample, plus the left-main-hand sniper mirror.
                        Matrix4f orientation = new Matrix4f().rotate(rotation).scale(sniper ? side * .57F : .63F,
                              sniper ? .57F : .63F, sniper ? .57F : .63F).translate(.02F, -.03F, .04F).rotateX(.17F);
                        Matrix4f savedOrientation = new Matrix4f(orientation);
                        Vector3f savedStock = new Vector3f(stock);
                        Vector3f mount = ThirdPersonWeaponPose.shoulderMount(contact, orientation, stock);
                        check(mount.isFinite(), "Shoulder mount remains finite at vertical pitch");
                        check(orientation.transformPosition(new Vector3f(stock)).add(mount).distance(contact) < 1E-5F,
                              "Animated rear pad stays on the shoulder at either scale and handedness");
                        check(contact.equals(savedContact) && stock.equals(savedStock) && orientation.equals(savedOrientation),
                              "Stock solving cannot change sampled contact, scale, orientation or animation");
                    }
                }
            }
        for (float side : new float[]{-1, 1}) {
            Vector3f angles = ThirdPersonWeaponPose.headAngles(ThirdPersonWeaponPose.rotation(-side * .65F, .12F)
                  .transform(new Vector3f(0, 0, -1)));
            check(Math.abs(angles.y + side * .65F) < 1E-5F && Math.abs(angles.x - .12F) < 1E-5F,
                  "Original hip-hold offset is also the head direction, rather than a second added offset");
        }
        for (float yaw : new float[]{-(float)Math.PI, -(float)Math.PI / 2, -(float)Math.PI / 2 + 1E-6F, 0,
              (float)Math.PI / 2 - 1E-6F, (float)Math.PI / 2, (float)Math.PI})
            for (float crouch : new float[]{0, .5F}) for (float nativeYaw : new float[]{0, .2F})
                for (float nativeRoll : new float[]{0, .08F}) {
                    Vector3f angles = ThirdPersonWeaponPose.turnedAngles(yaw, crouch, nativeYaw, nativeRoll);
                    Matrix4f expected = new Matrix4f().rotationY(yaw).rotateZ(nativeRoll).rotateY(nativeYaw).rotateX(crouch);
                    Quaternionf actual = new Quaternionf().rotationZYX(angles.z, angles.y, angles.x);
                    for (Vector3f axis : new Vector3f[]{new Vector3f(0,0,-1), new Vector3f(0,-1,0), new Vector3f(1,0,0)})
                        check(expected.transformDirection(new Vector3f(axis)).distance(actual.transform(new Vector3f(axis))) < 1E-5F,
                              "Body turn preserves all axes at +/-90 yaw, including crouching and existing roll");
                }
        System.out.println("PASS weapon pose: " + assertions + " contract assertions; full native setupAnim sweeps run in client QA");
    }
    private static void check(boolean value, String label) {
        assertions++;
        if (!value) throw new AssertionError(label);
    }
}
