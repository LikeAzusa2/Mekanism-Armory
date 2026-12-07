package dev.likeazusa2.mekanismarmory.common.item;

import mekanism.api.gear.IModuleHelper;
import mekanism.common.content.gear.IModuleContainerItem;
import mekanism.common.item.ItemEnergized;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.network.chat.Component;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import java.util.List;
import net.minecraft.world.level.Level;

/** Native energized module container. Right use is ADS only; charge/release is a separate server intent. */
public class MekaSniperItem extends ItemEnergized implements IModuleContainerItem {
    public static final int ADS_USE_DURATION = 72_000;

    public MekaSniperItem(Properties properties) {
        super(IModuleHelper.INSTANCE.applyModuleContainerProperties(properties.stacksTo(1).rarity(Rarity.EPIC).setNoRepair()));
    }

    @Override
    public boolean supportsSlotType(ItemStack stack, EquipmentSlot slot) {
        return slot == EquipmentSlot.MAINHAND;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND || !player.isAlive() || player.isSpectator() || !player.isAddedToLevel()) {
            return InteractionResultHolder.pass(stack);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return ADS_USE_DURATION;
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return UseAnim.BOW;
    }

    @Override
    public boolean isEnchantable(ItemStack stack) {
        return false;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.mekanismarmory.sniper_ammo_type", SniperState.getAmmoType(stack).getTextComponent()));
        tooltip.add(Component.translatable("tooltip.mekanismarmory.magazine_rounds", SniperState.getRounds(stack), SniperMagazineItem.CAPACITY));
    }
}
