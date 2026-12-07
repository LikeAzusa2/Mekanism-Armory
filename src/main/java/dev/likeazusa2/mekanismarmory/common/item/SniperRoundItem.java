package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

/** Loose production ammunition; magazine identity is supplied by the exact registered item. */
public final class SniperRoundItem extends Item {
    private final SniperAmmoType ammoType;

    public SniperRoundItem(Properties properties, SniperAmmoType ammoType) {
        super(properties);
        this.ammoType = ammoType;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        String prefix = "tooltip.mekanismarmory.ammo_" + ammoType.getSerializedName();
        tooltip.add(Component.translatable(prefix + ".effect").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable(prefix + ".cost").withStyle(ChatFormatting.GRAY));
        if (ammoType == SniperAmmoType.NULLPOINT) {
            tooltip.add(Component.translatable(prefix + ".protection").withStyle(ChatFormatting.GRAY));
        }
    }
}
