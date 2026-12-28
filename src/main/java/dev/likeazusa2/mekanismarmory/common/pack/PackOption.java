package dev.likeazusa2.mekanismarmory.common.pack;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData;
import net.minecraft.world.item.ItemStack;

public enum PackOption {
    ENABLED(1), PICKUP(1), SPARE(2), TOP_UP(3), SWAP(3), PHASE(4), WIRELESS(5), CANISTERS(5), RETURN_EMPTY(5);

    public final int tier;
    PackOption(int tier) { this.tier = tier; }

    public boolean on(ItemStack stack) {
        return stack.getItem() instanceof AmmoPack pack && pack.tier >= tier
              && (stack.getOrDefault(ArmoryGunData.PACK_DISABLED, 0) & 1 << ordinal()) == 0;
    }

    void toggle(ItemStack stack) {
        stack.set(ArmoryGunData.PACK_DISABLED, stack.getOrDefault(ArmoryGunData.PACK_DISABLED, 0) ^ (1 << ordinal()));
    }
}
