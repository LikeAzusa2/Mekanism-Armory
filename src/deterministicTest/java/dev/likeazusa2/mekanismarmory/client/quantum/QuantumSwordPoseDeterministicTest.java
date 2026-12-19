package dev.likeazusa2.mekanismarmory.client.quantum;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.renderer.block.model.ItemTransform;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Checks the blade in world space, including the native entity renderer's inverted model Y axis. */
public final class QuantumSwordPoseDeterministicTest {
    private static int assertions;

    private QuantumSwordPoseDeterministicTest() {
    }

    public static void main(String[] args) throws Exception {
        Gson gson = new GsonBuilder().registerTypeAdapter(ItemTransform.class, new ItemTransform.Deserializer()).create();
        var display = JsonParser.parseString(Files.readString(Path.of(
              "src/main/resources/assets/mekanismarmory/models/item/atomic_edge.json"))).getAsJsonObject().getAsJsonObject("display");
        for (boolean slim : new boolean[]{false, true}) {
            for (HumanoidArm main : HumanoidArm.values()) {
                int side = main == HumanoidArm.RIGHT ? 1 : -1;
                var level = QuantumSwordPose.aim(0, 0, 0, 0, main);
                float raised = QuantumSwordPose.RAISE_TICKS;
                check(QuantumSwordPose.thirdPersonSupport(new QuantumSwordPose.Motion(level, 0, -1, false)) == 0F,
                      "The support arm starts at rest");
                var halfway = new QuantumSwordPose.Motion(level, raised / 2, -1, false);
                var earlyRelease = new QuantumSwordPose.Motion(level, raised / 2, 0, true);
                check(QuantumSwordPose.thirdPersonSupport(halfway) == .5F
                      && QuantumSwordPose.thirdPersonSupport(earlyRelease) == .5F, "Early release preserves support");
                check(QuantumSwordPose.thirdPersonSupport(new QuantumSwordPose.Motion(level, raised,
                      QuantumSwordPose.releaseDuration(), true)) == 0F, "Recovery releases the support hand");
                ItemTransform displayTransform = gson.fromJson(display.get(side > 0
                      ? "thirdperson_righthand" : "thirdperson_lefthand"), ItemTransform.class);
                for (boolean crouching : new boolean[]{false, true}) {
                    PlayerModel<LivingEntity> model = new PlayerModel<>(
                          PlayerModel.createMesh(CubeDeformation.NONE, slim).getRoot().bake(64, 64), slim);
                    ModelPart mainPart = main == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
                    ModelPart offPart = main == HumanoidArm.RIGHT ? model.leftArm : model.rightArm;
                    if (crouching) {
                        mainPart.y += 3.2F;
                        offPart.y += 3.2F;
                        mainPart.z = offPart.z = 4F;
                    }
                    for (float nativeArmPitch : new float[]{-1.2F, -.2F, .6F}) {
                        mainPart.xRot = nativeArmPitch;
                        PoseStack hand = new PoseStack();
                        model.translateToHand(main, hand);
                        hand.mulPose(Axis.XP.rotationDegrees(-90F));
                        hand.mulPose(Axis.YP.rotationDegrees(180F));
                        hand.translate(side / 16F, .125F, -.625F);
                        displayTransform.apply(side < 0, hand);
                        Matrix4f restMatrix = new Matrix4f(hand.last().pose());
                        var rest = QuantumSwordPose.Rest.of(restMatrix);
                        check(Math.abs(rest.scale() - .85F) < 1E-6F, "Keep the actual third-person display scale");
                        for (float tilt : new float[]{-40, 0, 40}) {
                            for (float turn : new float[]{-50, 0, 50}) {
                                var aim = QuantumSwordPose.aim(0, 0, turn * side, -tilt, main);
                                var start = QuantumSwordPose.solveThirdPerson(rest,
                                      new QuantumSwordPose.Motion(aim, 0, -1, false), side);
                                near(start.tip(), rest.tip(), 1E-6, "Raising starts at the unchanged vanilla hold");
                                var hold = QuantumSwordPose.solveThirdPerson(rest,
                                      new QuantumSwordPose.Motion(aim, QuantumSwordPose.RAISE_TICKS, -1, false), side);
                                var release = QuantumSwordPose.solveThirdPerson(rest,
                                      new QuantumSwordPose.Motion(aim, QuantumSwordPose.RAISE_TICKS, 0, true), side);
                                near(hold.tip(), release.tip(), 1E-6, "Releasing cannot flip the raised blade");
                                for (float yaw : new float[]{-180, -90, 0, 90, 180}) {
                                    // LivingEntityRenderer.render applies this scale before drawing the model and held item.
                                    Matrix4f modelToWorld = new Matrix4f().rotateY((float) Math.toRadians(yaw)).scale(-1, -1, 1);
                                    upright(hold, restMatrix, modelToWorld, "charged guard");
                                    for (int frame = 0; frame <= 48; frame++) {
                                        float age = QuantumSwordPose.SLASH_TICKS * frame / 48F;
                                        var motion = new QuantumSwordPose.Motion(aim, QuantumSwordPose.RAISE_TICKS, age, true);
                                        var pose = QuantumSwordPose.solveThirdPerson(rest, motion, side);
                                        upright(pose, restMatrix, modelToWorld, "slash age=" + age + " hand=" + main);
                                        for (boolean freeOffhand : new boolean[]{false, true}) {
                                            double reach = Math.hypot((slim ? .5 : 1) / 16D, 8.25 / 16D);
                                            var fitted = QuantumSwordPose.fit(pose, shoulder(mainPart), reach,
                                                  shoulder(offPart), reach, freeOffhand, QuantumSwordPose.thirdPersonSupport(motion));
                                            if (freeOffhand) {
                                                check(Math.abs(fitted.offGrip().distanceTo(shoulder(offPart)) - reach) < 1E-6,
                                                      "The support hand stays on the pommel throughout the slash");
                                            }
                                            near(fitted.blade(), pose.blade(), 1E-6, "Fitting to the arms preserves the blade direction");
                                            check(Math.abs(fitted.grip().distanceTo(shoulder(mainPart)) - reach) < 1E-6,
                                                  "The main grip remains on the unchanged arm's reach");
                                        }
                                    }
                                }
                                var end = QuantumSwordPose.solveThirdPerson(rest, new QuantumSwordPose.Motion(aim,
                                      QuantumSwordPose.RAISE_TICKS, QuantumSwordPose.SLASH_TICKS, true), side);
                                var recover = QuantumSwordPose.solveThirdPerson(rest, new QuantumSwordPose.Motion(aim,
                                      QuantumSwordPose.RAISE_TICKS, QuantumSwordPose.SLASH_TICKS + .001F, true), side);
                                near(end.tip(), recover.tip(), 1E-4, "Recovery starts continuously at the end of the slash");
                                var recovered = QuantumSwordPose.solveThirdPerson(rest, new QuantumSwordPose.Motion(aim,
                                      QuantumSwordPose.RAISE_TICKS, QuantumSwordPose.releaseDuration(), true), side);
                                near(recovered.tip(), rest.tip(), 1E-6, "Recovery returns to the original item transform");
                                near(recovered.grip(), rest.grip(), 1E-6, "Recovery returns the original grip");
                            }
                        }
                    }
                }
            }
        }
        System.out.println("PASS quantum third-person sword: " + assertions
              + " world-direction, native-display, arm-reach and transition assertions");
    }

    private static void upright(QuantumSwordPose.Pose pose, Matrix4f restMatrix, Matrix4f modelToWorld, String phase) {
        Matrix4f rendered = new Matrix4f(modelToWorld).mul(pose.matrix()).mul(restMatrix);
        Vector3f grip = rendered.transformPosition(new Vector3f(0, QuantumSwordPose.GRIP_Y, 0));
        Vector3f tip = rendered.transformPosition(new Vector3f(0, QuantumSwordPose.TIP_Y, 0));
        check(tip.y > grip.y, "The blade tip must stay above the grip in world space: " + phase
              + " vertical distance=" + (tip.y - grip.y));
        check(Math.abs(tip.distance(grip) - pose.rest().length()) < 2E-6,
              "Fixing the orientation cannot change blade length");
        Vec3 expectedTip = pose.tip();
        Vector3f expectedWorld = modelToWorld.transformPosition(new Vector3f(
              (float) expectedTip.x, (float) expectedTip.y, (float) expectedTip.z));
        check(tip.distance(expectedWorld) < 2E-6, "The rendered matrix matches the pose consumed by the hand targets");
    }

    private static Vec3 shoulder(ModelPart part) {
        return new Vec3(part.x / 16D, part.y / 16D, part.z / 16D);
    }

    private static void near(Vec3 actual, Vec3 expected, double tolerance, String label) {
        check(actual.distanceTo(expected) < tolerance, label);
    }

    private static void check(boolean condition, String label) {
        assertions++;
        if (!condition) {
            throw new AssertionError(label);
        }
    }
}
