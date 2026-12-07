package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Independent five-tick ADS transition; optics operate on the final configured world FOV. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class SniperView {
    private static final Map<UUID, Transition> VIEWS = new HashMap<>();
    private static final Map<UUID, Equipped> EQUIPPED = new HashMap<>();
    public static final float FIRST_PERSON_SCALE = 0.72F;

    private SniperView() { }

    public static float adsProgress(float partialTick) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !(player.getMainHandItem().getItem() instanceof MekaSniperItem)) return 0;
        return adsFor(player.getUUID(), player.getMainHandItem(), partialTick);
    }

    public static float adsFor(UUID shooter, ItemStack stack, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        if (shooter == null || mc.level == null) return 0;
        var player = mc.level.getPlayerByUUID(shooter);
        if (!(player instanceof AbstractClientPlayer)) return 0;
        boolean aiming = player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND
              && player.getUseItem().getItem() instanceof MekaSniperItem;
        if (player == mc.player) {
            aiming = aiming && mc.screen == null && mc.isWindowActive();
        }
        aiming &= player.isAlive() && !player.isSpectator() && !SniperClientState.busyFor(shooter, stack, partialTick);
        double now = SniperClientState.clientTicks(partialTick);
        Transition transition = VIEWS.computeIfAbsent(shooter, ignored -> new Transition(now));
        UUID weapon = SniperState.getWeaponId(stack);
        if (transition.weapon != null && !Objects.equals(transition.weapon, weapon)) {
            transition.from = 0;
            transition.start = now;
            transition.entering = false;
        }
        transition.weapon = weapon;
        float value = transition.value(now);
        if (transition.entering != aiming) {
            transition.from = value;
            transition.start = now;
            transition.entering = aiming;
        }
        return transition.value(now);
    }

    static boolean entering(UUID shooter) {
        Transition t = VIEWS.get(shooter);
        return t != null && t.entering;
    }

    static void tickLocal(LocalPlayer player) {
        if (player.getMainHandItem().getItem() instanceof MekaSniperItem) {
            adsFor(player.getUUID(),player.getMainHandItem(),0);
        } else {
            VIEWS.remove(player.getUUID());
            EQUIPPED.remove(player.getUUID());
        }
    }

    static double equipSeconds(UUID shooter, ItemStack stack, float partialTick) {
        double now = SniperClientState.clientTicks(partialTick);
        UUID weapon = SniperState.getWeaponId(stack);
        Equipped equipped = EQUIPPED.get(shooter);
        if (equipped == null || equipped.weapon != null && !Objects.equals(equipped.weapon, weapon) || now - equipped.lastSeen > 2) {
            equipped = new Equipped(weapon, now);
            EQUIPPED.put(shooter, equipped);
        }
        equipped.weapon = weapon;
        equipped.lastSeen = now;
        return (now - equipped.started) / 20;
    }

    /** Model export coordinates -> native first-person hand frame. Geometry is already measured in blocks. */
    public static Matrix4f firstPersonMount(HumanoidArm mainArm, float ads) {
        int side = mainArm == HumanoidArm.RIGHT ? 1 : -1;
        Vector3f hip = new Vector3f(side * 0.29F, -0.43F, -0.92F);
        // Compensate only the authored terminal ADS root. Phase recoil/handling remains inside that frame.
        Quaternionf aimRotation = new Quaternionf().rotationX((float) Math.toRadians(1));
        Vector3f eye = new Vector3f(0, 7.15F / 16F, 1.55F / 16F);
        new Matrix4f().translation(0, 0.06875F, -0.15625F).rotateX((float) Math.toRadians(-1)).transformPosition(eye);
        Vector3f aimed = aimRotation.transform(eye.mul(FIRST_PERSON_SCALE)).negate().add(0, 0, -0.40F);
        Vector3f translation = hip.lerp(aimed, ads);
        Quaternionf rotation = new Quaternionf().slerp(aimRotation, ads);
        return new Matrix4f().translation(translation).rotate(rotation).scale(side * FIRST_PERSON_SCALE, FIRST_PERSON_SCALE, FIRST_PERSON_SCALE);
    }

    public static void applyFirstPerson(PoseStack pose, LocalPlayer player, ItemStack stack, HumanoidArm arm, float partialTick) {
        boolean left = arm == HumanoidArm.LEFT;
        ItemDisplayContext context = left ? ItemDisplayContext.FIRST_PERSON_LEFT_HAND : ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
        pose.mulPose(firstPersonMount(arm, adsFor(player.getUUID(), stack, partialTick)));
        PoseStack display = new PoseStack();
        Minecraft.getInstance().getItemRenderer().getModel(stack, player.level(), player, player.getId() + context.ordinal())
              .applyTransform(context, display, left);
        pose.mulPose(new Matrix4f(display.last().pose()).invert());
    }

    @SubscribeEvent
    public static void fov(ViewportEvent.ComputeFov event) {
        Minecraft mc = Minecraft.getInstance();
        if (!event.usedConfiguredFov() || mc.player == null || mc.getCameraEntity() != mc.player
              || !mc.options.getCameraType().isFirstPerson()) return;
        float ads = adsProgress((float) event.getPartialTick());
        if (ads <= 0 || !Double.isFinite(event.getFOV()) || event.getFOV() <= 0 || event.getFOV() >= 180) return;
        event.setFOV(zoomFov(event.getFOV(), ads));
    }

    /** Exact 4x tan-half-FOV optics at full ADS, preserving the native FOV before this lens. */
    public static double zoomFov(double unscopedDegrees, float adsProgress) {
        double magnificationFactor = 1 - 0.75 * Math.clamp(adsProgress, 0, 1);
        return Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(unscopedDegrees) * 0.5) * magnificationFactor));
    }

    static void reset() { VIEWS.clear(); EQUIPPED.clear(); }

    private static final class Transition {
        UUID weapon;
        boolean entering;
        float from;
        double start;
        Transition(double start) { this.start = start; }
        float value(double now) { return (float) Math.clamp(from + (entering ? 1 : -1) * Math.max(0, now - start) / 5, 0, 1); }
    }

    private static final class Equipped {
        UUID weapon;
        final double started;
        double lastSeen;
        Equipped(UUID weapon, double started) { this.weapon = weapon; this.started = lastSeen = started; }
    }
}
