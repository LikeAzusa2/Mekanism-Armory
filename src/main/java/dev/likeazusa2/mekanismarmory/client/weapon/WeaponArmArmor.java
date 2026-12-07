package dev.likeazusa2.mekanismarmory.client.weapon;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.client.omega.OmegaArmorGeometry.Piece;
import dev.likeazusa2.mekanismarmory.client.omega.OmegaArmorRenderer;
import mekanism.client.render.armor.ISpecialGear;
import mekanism.client.render.armor.MekaSuitArmor;
import mekanism.common.item.gear.ItemMekaSuitArmor;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

/**
 * Mekanism's native first-person armor pass, using the weapon's already fitted arm transform.
 *
 * <p>Native MekaSuit chest armor keeps calling {@link MekaSuitArmor#renderArm} so its color, modules and materials are
 * preserved exactly. The Meka-Omega chest armor is a native {@link ItemMekaSuitArmor} subtype whose client extension returns
 * an {@link OmegaArmorRenderer} instead of a {@link MekaSuitArmor}; for it this class renders the Omega arm geometry in the
 * same fitted pose through the renderer's own {@code renderArm} (never by casting the renderer to the native type). Bare
 * players still fall through to the existing weapon code (skin/sleeves), because {@link #render} returns {@code false} when no
 * Meka-family chest armor is worn.
 */
public final class WeaponArmArmor {
    private WeaponArmArmor() { }

    public static boolean render(PoseStack pose, MultiBufferSource buffers, int light, AbstractClientPlayer player,
                                 PlayerModel<?> model, HumanoidArm side) {
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (!(chest.getItem() instanceof ItemMekaSuitArmor)) return false;
        if (!(IClientItemExtensions.of(chest) instanceof ISpecialGear gear)) return false;
        var gearModel = gear.gearModel();
        if (gearModel instanceof MekaSuitArmor mekaSuit) {
            //Native MekaSuit: preserve the exact native arm render (color, modules, materials).
            mekaSuit.renderArm(model, pose, buffers, light, OverlayTexture.NO_OVERLAY, player, chest, side == HumanoidArm.RIGHT);
            return true;
        }
        if (gearModel instanceof OmegaArmorRenderer omega && omega.piece() == Piece.BODYARMOR) {
            return omega.renderArm(model, pose, buffers, light, OverlayTexture.NO_OVERLAY, player, chest,
                  side == HumanoidArm.RIGHT);
        }
        return false;
    }
}
