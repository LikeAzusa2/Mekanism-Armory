package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.util.Mth;

/** View-space motion before the shared grip and support-hand transforms. */
final class RifleDrawPose {
    private RifleDrawPose() { }

    static void apply(PoseStack pose, int side, float progress, float aim) {
        if (progress >= 1F || aim >= 1F) return;
        float weight = 1F - aim;
        float lift = (1F - ease(progress / 0.76F)) * weight;
        float roll = (1F - ease((progress - 0.12F) / 0.84F)) * weight;
        // The lift brakes before the wrist finishes turning. A small overshoot settles without a hard stop.
        float settle = ease((progress - 0.38F) / 0.34F) * (1F - ease((progress - 0.72F) / 0.28F)) * weight;
        pose.translate(side * (0.16F * lift - 0.025F * settle), -0.23F * lift + 0.028F * settle, 0.09F * roll);
        pose.mulPose(Axis.XP.rotationDegrees(-13F * lift + 1.5F * settle));
        pose.mulPose(Axis.YP.rotationDegrees(side * 7F * roll));
        pose.mulPose(Axis.ZP.rotationDegrees(side * 24F * roll));
    }

    private static float ease(float t) {
        t = Mth.clamp(t, 0F, 1F);
        return t * t * (3F - 2F * t);
    }
}
