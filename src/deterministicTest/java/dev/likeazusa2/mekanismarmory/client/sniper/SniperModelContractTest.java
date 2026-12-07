package dev.likeazusa2.mekanismarmory.client.sniper;

import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.joml.Vector3f;
import net.minecraft.world.entity.HumanoidArm;

/** Exercises the packaged, converted model clips rather than duplicating their curves in a test. */
public final class SniperModelContractTest {
    private static int checks;
    private SniperModelContractTest() { }

    public static void run() {
        try (var in = SniperModelContractTest.class.getResourceAsStream("/assets/mekanismarmory/animations/meka_sniper.json")) {
            if (in == null) throw new AssertionError("Missing packaged sniper animation");
            var json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            var parse = SniperAnimation.class.getDeclaredMethod("parse", com.google.gson.JsonObject.class);
            parse.setAccessible(true);
            var data = SniperAnimation.class.getDeclaredField("data");
            data.setAccessible(true);
            Object previous = data.get(null);
            try {
                data.set(null, parse.invoke(null, json));
                for (float progress : new float[]{0, .01F, .25F, .5F, .75F, .999F, 1}) {
                    var frame = SniperAnimation.sampleClip("charge_up", progress * 1.5);
                    check(frame.visible("charge_fill") == (progress > 0), "Zero fill must be hidden");
                    check(frame.visible("charge_ready") == (progress == 1), "Ready requires full charge");
                    if (progress > 0) {
                        Vector3f pivot = point(frame, "charge_fill", new Vector3f(0, 3.56F, 10.65F).div(16));
                        Vector3f end = point(frame, "charge_fill", new Vector3f(0, 3.56F, 5.4F).div(16));
                        check(pivot.distance(new Vector3f(0, 3.56F, 10.65F).div(16)) < 1E-5F, "Stock fill pivot is stationary");
                        check(Math.abs(pivot.distance(end) - 5.25F / 16F * progress) < 1E-5F, "Length equals actual charge");
                    }
                }
                for (String clip : new String[]{"idle","equip","fire","bolt_cycle","reload_tactical","reload_empty","charge_up","charge_release"}) {
                    double duration = json.getAsJsonObject("clips").getAsJsonObject(clip).get("duration").getAsDouble();
                    for (int i = 0; i <= 64; i++) {
                        double time = duration * i / 64;
                        var frame = SniperAnimation.sampleClip(clip, time);
                        for (String part : SniperAnimation.PARTS) check(frame.partTransform(part).isFinite(), "Finite part matrix: " + clip + "/" + part);
                        boolean boltContact = clip.equals("bolt_cycle") && time >= .1 && time <= 1;
                        boolean magazineContact = (clip.equals("reload_tactical") || clip.equals("reload_empty")) && time >= .4 && time <= 2;
                        if (boltContact) check(frame.handTarget(true).distance(point(frame, "bolt", new Vector3f(2.91F,1.35F,-5.8F).div(16))) < .001F, "Primary palm follows new bolt handle");
                        else if (!clip.equals("reload_empty") && !clip.equals("bolt_cycle")) check(frame.handTarget(true).distance(point(frame, "fixed", new Vector3f())) < 1E-5F, "Primary palm remains on new grip");
                        if (magazineContact) check(frame.handTarget(false).distance(point(frame, "magazine", new Vector3f(0,-4.85F,-4.705F).div(16))) < .001F, "Support palm follows new magazine");
                    }
                }
                for (HumanoidArm side : HumanoidArm.values()) {
                    var ads = SniperAnimation.sampleClip("ads_in", .25);
                    Vector3f eye = point(ads, "fixed", new Vector3f(0,7.15F,1.55F).div(16));
                    eye = SniperView.firstPersonMount(side, 1).transformPosition(eye);
                    check(eye.distance(new Vector3f(0,0,-.4F)) < 1E-5F, "New optic reaches view axis for either hand");
                }
            } finally { data.set(null, previous); }
            System.out.println("PASS integrated sniper model: " + checks + " packaged-animation assertions");
        } catch (ReflectiveOperationException | java.io.IOException e) { throw new AssertionError(e); }
    }

    private static Vector3f point(SniperAnimation.Frame frame, String part, Vector3f point) {
        return frame.partTransform(part).transformPosition(new Vector3f(point).add(.5F,.5F,.5F)).sub(.5F,.5F,.5F);
    }
    private static void check(boolean value, String label) {
        checks++;
        if (!value) throw new AssertionError(label);
    }
}
