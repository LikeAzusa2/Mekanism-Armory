package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/** Empty by default; only this item is compatible with the sniper's five-round magazine well. */
public class SniperMagazineItem extends Item {
    public static final int CAPACITY = 5;

    public SniperMagazineItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    public int capacity() {
        return CAPACITY;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.mekanismarmory.sniper_ammo_type",
              SniperState.getAmmoType(stack).getTextComponent()).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.mekanismarmory.magazine_rounds", SniperState.getRounds(stack), CAPACITY)
              .withStyle(ChatFormatting.GRAY));
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return SniperState.getRounds(stack) > 0;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Math.round(13.0F * SniperState.getRounds(stack) / CAPACITY);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return 0x3FC1C9;
    }
}
