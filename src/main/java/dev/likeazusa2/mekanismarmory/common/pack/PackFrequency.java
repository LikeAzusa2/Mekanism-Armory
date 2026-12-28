package dev.likeazusa2.mekanismarmory.common.pack;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import mekanism.common.content.qio.QIOFrequency;
import mekanism.common.inventory.container.IEmptyContainer;
import mekanism.common.inventory.container.item.FrequencyItemContainer;
import mekanism.common.lib.frequency.FrequencyType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public final class PackFrequency extends FrequencyItemContainer<QIOFrequency> implements IEmptyContainer {
    public PackFrequency(int id, Inventory inv, InteractionHand hand, ItemStack stack) {
        super(ArmoryIndustryRegistration.PACK_FREQUENCY, id, inv, hand, stack);
    }

    @Override protected FrequencyType<QIOFrequency> getFrequencyType() { return FrequencyType.QIO; }

    @Override public boolean stillValid(Player player) {
        return super.stillValid(player) && (getLevel().isClientSide ||
              player.getItemInHand(hand) == stack && stack.is(AmmoPack.ITEMS.get(4)) && canPlayerAccess(player));
    }

    public ItemStack pack() { return inv.player.getItemInHand(hand); }

    @Override public boolean clickMenuButton(Player player, int id) {
        if (!(player instanceof ServerPlayer server) || player.containerMenu != this || !stillValid(player) || stack.getCount()!=1) return false;
        if (id==0) ArmoryIndustryRegistration.PACK_MENU.tryOpenGui(server, hand, stack);
        else if (id==1) {
            // Unlink just the carried item. Never delete the network or its drives.
            stack.remove(mekanism.common.registries.MekanismDataComponents.QIO_FREQUENCY);
        } else if (id==PackOption.WIRELESS.ordinal() || id==PackOption.CANISTERS.ordinal() || id==PackOption.RETURN_EMPTY.ordinal()) {
            PackOption.values()[id].toggle(stack);
        } else if (!PackMenu.adjustTarget(stack,5,id)) return false;
        inv.setChanged();
        return true;
    }
}
