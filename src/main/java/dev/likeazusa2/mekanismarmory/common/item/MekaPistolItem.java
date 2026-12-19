package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.common.module.PistolModule;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponDamageText;
import java.util.List;
import mekanism.api.gear.IModuleHelper;
import mekanism.common.content.gear.IModuleContainerItem;
import mekanism.common.item.ItemEnergized;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;

public final class MekaPistolItem extends ItemEnergized implements IModuleContainerItem {
    public MekaPistolItem(Properties properties) {
        super(IModuleHelper.INSTANCE.applyModuleContainerProperties(properties.stacksTo(1).rarity(Rarity.EPIC).setNoRepair()));
    }

    @Override
    public boolean supportsSlotType(ItemStack stack, EquipmentSlot slot) {
        return slot == EquipmentSlot.MAINHAND;
    }

    @Override
    public boolean isEnchantable(ItemStack stack) {
        return false;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(WeaponDamageText.pistol(PistolModule.bonusDamage(stack)));
    }
}
