package dev.likeazusa2.mekanismarmory.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.quantum.QuantumSlashRenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Redirects the third-person held sword draw of a player with an accepted Quantum Judgment action.
 *
 * <p>The hook only takes over when the renderer already prepared a matching action item for this
 * exact player, model and arm; the Armory Atomic Edge stack is then drawn once through the vanilla
 * {@code ItemInHandRenderer} with its own display transforms and a temporary pose. Everything else
 * renders vanilla.</p>
 */
@Mixin(ItemInHandLayer.class)
public abstract class QuantumHeldItemMixin {
    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void mekanismarmory$drawQuantumSword(LivingEntity entity, ItemStack stack, ItemDisplayContext context,
                                                 HumanoidArm arm, PoseStack pose, MultiBufferSource buffers, int light,
                                                 CallbackInfo ci) {
        if (entity instanceof AbstractClientPlayer player
                && ((ItemInHandLayer<?, ?>) (Object) this).getParentModel() instanceof PlayerModel<?> model
                && QuantumSlashRenderer.drawPlayerSword(model, player, stack, arm, pose, buffers, light)) {
            ci.cancel();
        }
    }
}
