package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

/**
 * Client item extensions of the Meka-Rifle: the custom renderer (BEWLR) and the complete first-person hand transform.
 *
 * <h2>First person</h2>
 * {@link #applyForgeHandTransform} returns {@code true} and implements the whole transform itself. That is required: the
 * rifle's native right-use is ADS and its use animation is bow/crossbow-like, so letting the vanilla use-animation branch run
 * would replace the intended rifle aim with the vanilla bow draw. Returning {@code true} skips <em>every</em> vanilla arm
 * transform for this item, so both branches below author the complete pose themselves. The authored item {@code display}
 * transforms are still applied exactly once afterwards by {@link net.minecraft.client.renderer.entity.ItemRenderer} before the
 * BEWLR runs. The rifle and both fitted arms share one selection clock and one view transform.
 *
 * <p>Both the aim pose and the hip-fire pose cancel the real baked first-person display matrix instead of guessing a
 * side-multiplied yaw and offset. While aiming, {@link MekaRifleAdsPose} centres the sight line. While not aiming,
 * {@link MekaRifleHipPose} frames the rifle at a deliberate lower trigger-side point in front of the eye; the old vanilla
 * baseline left this large rifle almost wholly below/right of the screen. The equip lowering is not part of either pose, so a
 * settled hold never inherits an equip bias. See those classes for the exact matrix order.
 *
 * <h2>Third person</h2>
 * The two-handed rifle hold is not supplied here: the pinned {@code HumanoidModel.ArmPose} of 1.21.1 cannot be extended with a
 * custom pose, so no arm pose is returned by these extensions. The hold is applied to the rendered player's own native arm parts
 * by {@link dev.likeazusa2.mekanismarmory.mixin.client.MekaRiflePlayerModelMixin} through {@link MekaRifleArmPose}. While the rifle is
 * actively used (ADS), the same interpolated aim amount drives its shoulder-mounted pose and fitted native arms. Recoil and
 * reload animation still play through the BEWLR for the exact rendered player.
 */
public final class MekaRifleClientExtensions implements IClientItemExtensions {

    private static final MekaRifleClientExtensions INSTANCE = new MekaRifleClientExtensions();

    private MekaRifleClientExtensions() {
    }

    public static MekaRifleClientExtensions get() {
        return INSTANCE;
    }

    @Override
    public BlockEntityWithoutLevelRenderer getCustomRenderer() {
        return MekaRifleBewlr.get();
    }

    @Override
    public boolean applyForgeHandTransform(PoseStack poseStack, LocalPlayer player, HumanoidArm arm, ItemStack itemInHand,
                                           float partialTick, float equipProcess, float swingProcess) {
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        float aim = RifleAim.progress(player, partialTick);
        // The hand event still reports the previous item's lowering phase when our renderer already owns the new stack.
        // Only use vanilla lowering while the outgoing rifle is still cached by the native renderer.
        float draw = player.getMainHandItem().is(itemInHand.getItem())
              ? RifleAim.drawProgress(player, partialTick) : 1F - equipProcess;
        RifleDrawPose.apply(poseStack, side, draw, aim);
        MekaRifleHipPose.apply(poseStack, player, itemInHand, side, arm == HumanoidArm.LEFT, aim);
        //Every vanilla arm transform for this item is implemented above; skip the rest so the bow use animation cannot win.
        return true;
    }
}
