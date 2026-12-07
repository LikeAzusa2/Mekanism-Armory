package dev.likeazusa2.mekanismarmory.client.omega;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.omega.OmegaArmorGeometry.Piece;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import mekanism.client.render.armor.ISpecialGear;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderArmEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

/**
 * First-person rendering of the Meka-Omega chest arms.
 *
 * <p>Mekanism's native {@code RenderTickHandler#renderArm} unconditionally casts the client extension's {@code gearModel()} of
 * every worn {@code ItemMekaSuitArmor} chest to the native {@code MekaSuitArmor}. The Omega chest is intentionally a different
 * {@code ICustomArmor}, so simply letting the native handler run would throw a {@code ClassCastException} as soon as an Omega
 * chest is worn in first person (including the QA scenarios that hold a normal item slot).
 *
 * <p>This game-bus subscriber therefore runs at {@link EventPriority#HIGHEST}, mirrors the native model preparation exactly and
 * renders the Omega arm itself, then cancels the event. NeoForge does not deliver a canceled event to listeners that did not opt
 * into {@code receiveCanceled}, so the native handler (default priority, default cancellation behavior) is never invoked and the
 * unsafe cast is never reached. Native MekaSuit chests are left completely untouched by this subscriber; the weapon first-person
 * arms keep using {@code WeaponArmArmor} and never depend on this event.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class OmegaArmRenderEvents {

    private OmegaArmRenderEvents() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRenderArm(RenderArmEvent event) {
        AbstractClientPlayer player = event.getPlayer();
        if (player == null) {
            return;
        }
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (!OmegaArmorItem.isOmega(chest)) {
            //Only Omega chests are affected; native MekaSuit keeps its own native renderer.
            return;
        }
        //Always cancel for an Omega chest: the native handler must not be reached even if the geometry is not loaded yet.
        event.setCanceled(true);
        if (!(IClientItemExtensions.of(chest) instanceof ISpecialGear gear)
              || !(gear.gearModel() instanceof OmegaArmorRenderer renderer)
              || renderer.piece() != Piece.BODYARMOR) {
            return;
        }
        if (!(Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer playerRenderer)) {
            return;
        }
        PlayerModel<AbstractClientPlayer> model = playerRenderer.getModel();
        //Exact native preparation: a neutral, empty-handed arm pose.
        model.setAllVisible(true);
        boolean rightHand = event.getArm() == HumanoidArm.RIGHT;
        if (rightHand) {
            model.rightArmPose = HumanoidModel.ArmPose.EMPTY;
        } else {
            model.leftArmPose = HumanoidModel.ArmPose.EMPTY;
        }
        model.attackTime = 0.0F;
        model.crouching = false;
        model.swimAmount = 0.0F;
        model.setupAnim(player, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F);
        renderer.renderArm(model, event.getPoseStack(), event.getMultiBufferSource(), event.getPackedLight(),
              OverlayTexture.NO_OVERLAY, player, chest, rightHand);
    }
}
