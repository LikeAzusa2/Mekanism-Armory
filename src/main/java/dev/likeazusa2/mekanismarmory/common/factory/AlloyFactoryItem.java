package dev.likeazusa2.mekanismarmory.common.factory;

import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.AlloyBlock;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import mekanism.common.item.block.machine.ItemBlockFactory;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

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
}
