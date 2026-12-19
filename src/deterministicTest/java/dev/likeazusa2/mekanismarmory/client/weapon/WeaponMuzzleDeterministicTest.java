package dev.likeazusa2.mekanismarmory.client.weapon;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

public final class WeaponMuzzleDeterministicTest {
    private static int assertions;
    public static void run() {
        anchor("art/models/meka_rifle/render_contract.json", "anchors_authoring_units", WeaponMuzzle.RIFLE_ANCHOR);
        anchor("art/models/meka_smart_pistol/model_contract.json", "anchors", WeaponMuzzle.PISTOL_ANCHOR);
        anchor("art/models/meka_sniper/model_contract.json", "anchors", WeaponMuzzle.SNIPER_ANCHOR);
        for (WeaponMuzzle.Kind kind : WeaponMuzzle.Kind.values()) for (boolean aiming : new boolean[]{false, true}) {
            Vec3 right = WeaponMuzzle.viewOffset(kind, HumanoidArm.RIGHT, aiming);
            Vec3 left = WeaponMuzzle.viewOffset(kind, HumanoidArm.LEFT, aiming);
            check(Math.abs(right.x + left.x) < 1E-6 && Math.abs(right.y-left.y) < 1E-6 && Math.abs(right.z-left.z) < 1E-6,
                  "Only lateral muzzle placement mirrors with the main arm");
            check(right.z < -.8 && right.y < 0, "The approved barrel tip stays in front of and below the eye");
        }
        for (float worldFov : new float[]{20, 50, 70, 110}) for (float handFov : new float[]{50, 70, 90})
            for (float yaw : new float[]{-3.14F, -1.57F, 0, 1.57F, 3.14F})
                for (float pitch : new float[]{-1.55F, 0, 1.55F}) for (float side : new float[]{-1, 1}) {
                    Matrix4f view = new Matrix4f().rotateX(pitch).rotateY(yaw);
                    Matrix4f worldProjection = perspective(worldFov), handProjection = perspective(handFov);
                    Vec3 camera = new Vec3(29_999_000.25, 89.5, -29_999_000.75);
                    Vector3f eye = new Vector3f(side * .26F, -.28525F, -1.6478125F);
                    Vector3f saved = new Vector3f(eye);
                    Vec3 muzzle = WeaponMuzzleEffects.Projection.toWorld(eye, handProjection, view, worldProjection, camera);
                    Vector4f actual = new Matrix4f(worldProjection).mul(view).transform(new Vector4f(
                          (float)(muzzle.x-camera.x),(float)(muzzle.y-camera.y),(float)(muzzle.z-camera.z),1));
                    Vector4f expected = handProjection.transform(new Vector4f(eye,1));
                    check(Math.abs(actual.x/actual.w-expected.x/expected.w)<2E-5
                          && Math.abs(actual.y/actual.w-expected.y/expected.w)<2E-5,
                          "World muzzle emission projects to the actual hand muzzle at every FOV, yaw, pitch and main arm");
                    Matrix4f model = new Matrix4f().translation(side * .26F, -.4F, -.58F).scale(.68F);
                    Matrix4f handView = new Matrix4f(view).invert();
                    Vec3 returned = WeaponMuzzleEffects.Projection.toModel(muzzle,camera,view,worldProjection,
                          handProjection,view,new Matrix4f(handView).mul(model));
                    Vector3f restored = model.transformPosition(new Vector3f((float)returned.x,(float)returned.y,(float)returned.z));
                    check(restored.distance(eye)<2E-4, "Mapping a world endpoint into the hand pass preserves its exact screen location");
                    check(saved.equals(eye), "Reading the muzzle cannot mutate the sampled anchor");
                }
        System.out.println("PASS weapon muzzle: " + assertions + " anchor and native-projection assertions");
    }
    private static Matrix4f perspective(float fov) { return new Matrix4f().perspective((float)Math.toRadians(fov),1.6F,.05F,512); }
    private static void anchor(String file, String group, Vec3 actual) {
        try (var reader=Files.newBufferedReader(Path.of(file))) {
            JsonArray expected=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject(group).getAsJsonArray("muzzle");
            check(actual.distanceTo(new Vec3(expected.get(0).getAsDouble()/16,expected.get(1).getAsDouble()/16,
                  expected.get(2).getAsDouble()/16))<1E-9,"Runtime muzzle must match the approved model contract: "+file);
        } catch (java.io.IOException error) { throw new AssertionError(error); }
    }
    private static void check(boolean value,String message) { assertions++; if(!value) throw new AssertionError(message); }
}
