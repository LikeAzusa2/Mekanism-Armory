package dev.likeazusa2.mekanismarmory.mixin;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoSaveCodec;
import net.minecraft.world.item.ItemStack;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Save entry guard installed before native strict/optional derivatives capture the stack codecs. */
@Mixin(value = ItemStack.class, remap = false)
public abstract class SniperAmmoSaveCodecMixin {
    @Shadow @Final @Mutable
    public static Codec<ItemStack> CODEC;

    @Shadow @Final @Mutable
    public static Codec<ItemStack> SINGLE_ITEM_CODEC;

    @Redirect(method = "<clinit>", at = @At(value = "FIELD",
          target = "Lnet/minecraft/world/item/ItemStack;CODEC:Lcom/mojang/serialization/Codec;", opcode = Opcodes.PUTSTATIC), require = 1)
    private static void mekanismarmory$guardWholeStackSave(Codec<ItemStack> nativeCodec) {
        CODEC = SniperAmmoSaveCodec.strict(nativeCodec);
    }

    @Redirect(method = "<clinit>", at = @At(value = "FIELD",
          target = "Lnet/minecraft/world/item/ItemStack;SINGLE_ITEM_CODEC:Lcom/mojang/serialization/Codec;", opcode = Opcodes.PUTSTATIC), require = 1)
    private static void mekanismarmory$guardSingleItemSave(Codec<ItemStack> nativeCodec) {
        SINGLE_ITEM_CODEC = SniperAmmoSaveCodec.strict(nativeCodec);
    }
}
