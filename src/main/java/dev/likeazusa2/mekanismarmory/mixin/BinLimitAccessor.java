package dev.likeazusa2.mekanismarmory.mixin;

import mekanism.common.inventory.slot.BasicInventorySlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = BasicInventorySlot.class, remap = false)
public interface BinLimitAccessor {
    @Mutable
    @Accessor("limit")
    void armory$limit(int value);
}
