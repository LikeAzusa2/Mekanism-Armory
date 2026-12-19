package dev.likeazusa2.mekanismarmory.common.omega;

import java.util.List;
import mekanism.common.item.gear.ItemMekaSuitArmor;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.fml.loading.FMLEnvironment;

/** Native Meka armor container with the approved Omega shell and a separate defense budget. */
public class OmegaArmorItem extends ItemMekaSuitArmor {
    public static final long BASE_ENERGY = 256_000_000L;
    public static final long BASE_CHARGE = 1_600_000L;
    public static final List<EquipmentSlot> ARMOR_SLOTS = List.of(
          EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.HEAD, EquipmentSlot.FEET);

    public OmegaArmorItem(ArmorItem.Type type, Item.Properties properties) {
        super(type, properties);
    }

    public static boolean isOmega(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof OmegaArmorItem;
    }

    public static boolean fullSet(LivingEntity wearer) {
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = wearer.getItemBySlot(slot);
            if (!(stack.getItem() instanceof OmegaArmorItem armor) || armor.getType().getSlot() != slot) {
                return false;
            }
        }
        return true;
    }

    public float absorptionShare() {
        return switch (getType()) {
            case HELMET, BOOTS -> 0.15F;
            case CHESTPLATE -> 0.4F;
            case LEGGINGS -> 0.3F;
            default -> 0F;
        };
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        // The native implementation reads the client-only details key. Tooltips are a client feature;
        // keeping the call off the dedicated-server path also preserves server-side item inspection.
        if (FMLEnvironment.dist.isClient()) {
            super.appendHoverText(stack, context, tooltip, flag);
        }
    }
}
