package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.factory.FactoryStacking;
import mekanism.common.inventory.slot.BasicInventorySlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

@Mixin(value=BasicInventorySlot.class,remap=false)
abstract class FactoryStorageMixin implements FactoryStacking.Storage {
    @Unique private int armory$limit;
    public void armory$capacity(int value) {armory$limit=value;}
    public int armory$capacity() {return armory$limit;}

    @ModifyReturnValue(method="getLimit",at=@At("RETURN"))
    private int armory$limit(int value,ItemStack stack) {
        return armory$limit==0 ? value : stack.isEmpty()?armory$limit:FactoryStacking.limit(value,armory$limit);
    }
}
