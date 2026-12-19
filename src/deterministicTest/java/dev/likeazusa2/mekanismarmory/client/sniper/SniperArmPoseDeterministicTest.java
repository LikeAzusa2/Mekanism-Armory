package dev.likeazusa2.mekanismarmory.client.sniper;

import dev.likeazusa2.mekanismarmory.client.weapon.ThirdPersonWeaponPose;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Check actual arm bases, not just grip contact, throughout continuous horizontal turns. */
public final class SniperArmPoseDeterministicTest {
    private static int assertions;
    private static float maximumBasisError, maximumPalmError;

    private SniperArmPoseDeterministicTest() { }

    public static void run() {
        thirdPersonAimFollowsView();
        thirdPersonTriggerFit();
        attachedShoulderFit();
        firstPersonFit();
        for (float palmX : new float[]{-.0625F, -.03125F, .03125F, .0625F})
            for (float palmY : new float[]{9F / 16F, 10F / 16F})
            for (float pitch : new float[]{-1.57F, -1.2F, 0, 1.2F, 1.57F})
                for (Vector3f grip : new Vector3f[]{new Vector3f(.1F,.2F,-.7F), new Vector3f(-.3F,.4F,-.6F),
                      new Vector3f(.2F,.1F,-.4F)}) {
                    Vector3f palm = new Vector3f(palmX, palmY, 0);
                    Vector3f shoulder = new Vector3f(palmX < 0 ? -.3125F : .3125F, .125F, .25F);
                    Vector3f offset = new Vector3f(grip).rotateX(pitch);
                    var base = SniperNativeArms.solve(palm, shoulder, new Vector3f(shoulder).add(offset), 0);
                    Quaternionf previous = null;
                    for (int degrees = -360; degrees <= 360; degrees++) {
                        float yaw = (float) Math.toRadians(degrees);
                        Vector3f rotatedShoulder = new Vector3f(shoulder).rotateY(yaw);
                        Vector3f target = new Vector3f(offset).rotateY(yaw).add(rotatedShoulder);
                        var solution = SniperNativeArms.solve(palm, rotatedShoulder, target, yaw);
                        ModelPart part = new ModelPart(List.of(), Map.of());
                        SniperNativeArms.apply(part, solution);
                        Quaternionf actual = new Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot);
                        Vector3f endpoint = actual.transform(new Vector3f(palm).mul(part.xScale, part.yScale, part.zScale)).add(rotatedShoulder);
                        maximumPalmError = Math.max(maximumPalmError, endpoint.distance(target));
                        check(endpoint.distance(target) < 1E-3F, "Rendered palm stays on grip: yaw=" + degrees
                              + " palm=" + palm + " pitch=" + pitch + " grip=" + grip + " error=" + endpoint.distance(target)
                              + " angles=" + part.xRot + "," + part.yRot + "," + part.zRot);
                        Quaternionf local = new Quaternionf().rotationY(-yaw).mul(actual);
                        for (Vector3f axis : new Vector3f[]{new Vector3f(1,0,0), new Vector3f(0,1,0), new Vector3f(0,0,1)}) {
                            Vector3f rendered = local.transform(new Vector3f(axis));
                            float basisError = rendered.distance(base.rotation().transform(new Vector3f(axis)));
                            maximumBasisError = Math.max(maximumBasisError, basisError);
                            // Float ModelPart/JOML half-angle reconstruction near pi has sub-0.06 degree error.
                            check(basisError < 1E-3F,
                                  "Arm has no extra torso-relative axial turn: yaw=" + degrees + " pitch=" + pitch
                                        + " palm=" + palm + " grip=" + grip + " error=" + rendered.distance(base.rotation().transform(new Vector3f(axis)))
                                        + " q=" + solution.rotation() + " actual=" + actual);
                            if (previous != null) check(rendered.distance(previous.transform(new Vector3f(axis))) < 1E-3F,
                                  "Arm bases stay continuous across yaw wrap and Euler singularities");
                        }
                        check(Math.abs(solution.stretch() - base.stretch()) < 1E-5F, "Turning cannot change arm reach");
                        previous = local;
                    }
                }
        for (float yaw : new float[]{-(float)Math.PI, -(float)Math.PI/2, (float)Math.PI/2, (float)Math.PI}) {
            Quaternionf rotation = new Quaternionf().rotationY(yaw);
            ModelPart part = new ModelPart(List.of(), Map.of());
            SniperNativeArms.apply(part, new SniperNativeArms.Solution(new Vector3f(), rotation, 1, 1));
            Quaternionf actual = new Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot);
            for (Vector3f axis : new Vector3f[]{new Vector3f(1,0,0),new Vector3f(0,1,0),new Vector3f(0,0,1)})
                check(actual.transform(new Vector3f(axis)).distance(rotation.transform(new Vector3f(axis))) < 1E-5F,
                      "Actual ModelPart preserves each arm axis at cardinal yaw");
        }
        System.out.println("PASS native arm rotation: " + assertions + " assertions; maximum basis error="
              + maximumBasisError + "; maximum palm error=" + maximumPalmError);
    }

    private static void thirdPersonAimFollowsView() {
        for (float yaw : new float[]{-3.14F, -1.57F, 0, 1.57F, 3.14F})
            for (float pitch : new float[]{-1.57F, 0, 1.57F}) {
                Vector3f expected = ThirdPersonWeaponPose.rotation(yaw, pitch)
                      .transform(new Vector3f(0, 0, -1));
                Vector3f actual = SniperPlayerPose.thirdPersonAimRotation(yaw, pitch)
                      .transform(new Vector3f(0, 0, -1));
                check(actual.distance(expected) < 1E-6F,
                      "Third-person sniper orientation follows the native head/view input without a neutral offset");
            }
    }

    private static void thirdPersonTriggerFit() {
        for (float palmX : new float[]{-.0625F, -.03125F, .03125F, .0625F}) {
            Vector3f original = new Vector3f(palmX, 9F / 16F, 0);
            for (boolean trigger : new boolean[]{false, true}) {
                Vector3f contact = SniperNativeArms.thirdPersonHandLocal(original, trigger);
                check(original.equals(new Vector3f(palmX, 9F / 16F, 0)), "Third-person contact cannot mutate first-person palm");
                check(contact.y == 10F / 16F, "Both third-person hands use the actual native hand end");
                check(contact.x == original.x && contact.z == original.z, "Keep native wide/slim palm width and depth");
                for (float yaw : new float[]{-3.14F, -1.57F, 0, 1.57F, 3.14F}) {
                    Vector3f shoulder = new Vector3f(-.3125F, .125F, 0).rotateY(yaw);
                    Vector3f target = new Vector3f(.06F, .1F, -.6F).rotateY(yaw).add(shoulder);
                    var before = SniperNativeArms.solve(original, shoulder, target, yaw);
                    var fitted = SniperNativeArms.solve(contact, shoulder, target, yaw);
                    check(Math.abs(fitted.stretch() - before.stretch() * .9F) < 1E-6F,
                          "Contact at the actual hand end avoids stretching either hand beyond its grip");
                    Vector3f endpoint = fitted.rotation().transform(new Vector3f(contact).mul(fitted.xScale(), fitted.stretch(), 1)).add(shoulder);
                    check(endpoint.distance(target) < 1E-5F, "Shorter trigger arm keeps the native hand end on the grip");
                    check(fitted.shoulder().equals(shoulder), "Shorter arm cannot move the shoulder or weapon stock");
                }
            }
        }
    }

    private static void attachedShoulderFit() {
        for (float palmX : new float[]{-.0625F, -.03125F, .03125F, .0625F})
            for (float pitch : new float[]{-1.57F, -1.2F, 0, 1.2F, 1.57F}) {
                Vector3f contact = new Vector3f(palmX, 10F / 16F, 0);
                Vector3f cap = new Vector3f(palmX, -2F / 16F, 0);
                Vector3f socket = new Vector3f(palmX < 0 ? -.3125F : .3125F, .125F, .25F);
                Vector3f offset = new Vector3f(-.35F, .12F, -.7F).rotateX(pitch);
                var base = SniperNativeArms.solveAttached(contact, socket, new Vector3f(socket).add(offset), 0);
                for (int degrees = -360; degrees <= 360; degrees++) {
                    float yaw = (float)Math.toRadians(degrees);
                    Vector3f root = new Vector3f(socket).rotateY(yaw);
                    Vector3f target = new Vector3f(offset).rotateY(yaw).add(root);
                    var fitted = SniperNativeArms.solveAttached(contact, root, target, yaw);
                    ModelPart part = new ModelPart(List.of(), Map.of());
                    SniperNativeArms.apply(part, fitted);
                    Quaternionf rotation = new Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot);
                    Vector3f pivot = new Vector3f(part.x, part.y, part.z).div(16);
                    Vector3f actualCap = rotation.transform(new Vector3f(cap).mul(part.xScale,part.yScale,part.zScale)).add(pivot);
                    Vector3f actualHand = rotation.transform(new Vector3f(contact).mul(part.xScale,part.yScale,part.zScale)).add(pivot);
                    check(actualCap.distance(root) < 1E-3F, "Actual upper arm cap stays attached to its torso socket");
                    check(actualHand.distance(target) < 1E-3F, "Actual native hand end stays on the grip");
                    check(part.xScale == 1 && part.zScale == 1, "Fitting must preserve native arm thickness");
                    check(Math.abs(fitted.stretch() - offset.length() / .75F) < 1E-5F,
                          "Reach uses all twelve native pixels from shoulder cap to hand end");
                    Quaternionf local = new Quaternionf().rotationY(-yaw).mul(rotation);
                    for (Vector3f axis : new Vector3f[]{new Vector3f(1,0,0),new Vector3f(0,1,0),new Vector3f(0,0,1)})
                        check(local.transform(new Vector3f(axis)).distance(base.rotation().transform(new Vector3f(axis))) < 1E-3F,
                              "Shoulder attachment must not reintroduce torso-relative arm spinning");
                }
            }
    }

    private static void firstPersonFit() {
        for (float palmX : new float[]{-.0625F, -.03125F, .03125F, .0625F})
            for (Vector3f target : new Vector3f[]{new Vector3f(.35F,-.57F,-.84F),new Vector3f(-.35F,-.57F,-.84F),new Vector3f(.1F,-.2F,-1.1F)}) {
                Vector3f palm = new Vector3f(palmX,10F/16F,0);
                Vector3f guide = new Vector3f(palmX < 0 ? .52F : -.52F,-.73F,-.4F);
                Vector3f saved = new Vector3f(target);
                var fitted = SniperNativeArms.solveFirstPerson(palm,guide,target);
                Vector3f hand = fitted.rotation().transform(new Vector3f(palm)).add(fitted.shoulder());
                check(hand.distance(target) < 1E-5F, "Unstretched first-person hand still reaches its actual contact");
                check(fitted.xScale() == 1 && fitted.stretch() == 1, "First-person skin and Meka armor keep native dimensions");
                check(target.equals(saved), "View-model fit cannot modify the sampled animation target");
            }
        var rest = new SniperAnimation.Frame("idle",0,0,Map.of(),Map.of(),new Vector3f(),new Vector3f(0,-.15F,-.8F));
        check(SniperFirstPerson.handTarget(rest,true).distance(new Vector3f(2.2F/16F,-3F/16F,1.8F/16F)) < 1E-6F,
              "Trigger hand is seated on the actual angled grip, below the receiver");
        check(SniperFirstPerson.handTarget(rest,false).equals(rest.handTarget(false)), "First-person support animation target stays intact");
        var bolt = new SniperAnimation.Frame("bolt_cycle",.4,0,Map.of(),Map.of(),new Vector3f(.3F,.1F,-.4F),new Vector3f());
        check(SniperFirstPerson.handTarget(bolt,true).equals(bolt.handTarget(true)), "Travelling bolt hand retains its authored contact");
    }

    private static void check(boolean condition, String label) {
        assertions++;
        if (!condition) throw new AssertionError(label);
    }
}
