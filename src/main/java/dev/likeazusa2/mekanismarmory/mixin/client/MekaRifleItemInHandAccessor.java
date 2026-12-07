package dev.likeazusa2.mekanismarmory.mixin.client;

import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read the native render cache without changing its equip animation or inventory. */
@Mixin(ItemInHandRenderer.class)
public interface MekaRifleItemInHandAccessor {

    @Accessor("offHandItem")
    ItemStack armory$getRenderedOffhandItem();
}
