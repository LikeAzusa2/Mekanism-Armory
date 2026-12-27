package dev.likeazusa2.mekanismarmory.common.factory;

import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.AlloyBlock;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import java.util.List;
import mekanism.common.item.block.machine.ItemBlockFactory;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

final class AlloyFactoryItem extends ItemBlockFactory {
    private final Rank rank;

    AlloyFactoryItem(AlloyBlock block, Properties properties) {
        super(block, properties);
        rank = block.rank;
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatable(getDescriptionId(stack)).withColor(rank.color);
    }

    @Override
    protected void addStats(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.addStats(stack, context, tooltip, flag);
        tooltip.add(Component.translatable("tooltip.mekanismarmory.factory_lanes",
              Component.literal(Integer.toString(rank.lanes)).withColor(rank.color)).withStyle(ChatFormatting.GRAY));
    }
}
