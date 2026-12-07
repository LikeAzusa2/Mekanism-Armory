package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import java.util.List;
import mekanism.api.annotations.NothingNullByDefault;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.jetbrains.annotations.NotNull;

/** One universal shell; ammunition identity and rounds belong to each stack. */
@NothingNullByDefault
public class GunMagazineItem extends Item {

    public static final int CAPACITY = 30;

    public GunMagazineItem(Properties properties) { super(properties.stacksTo(1)); }
    public int capacity() { return CAPACITY; }

    public static boolean isMagazineFor(ItemStack stack, GunMode mode) {
        return stack.getItem() instanceof GunMagazineItem && GunAmmoType.forMode(mode) != null
              && GunState.getAmmoType(stack) == GunAmmoType.forMode(mode);
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @NotNull Item.TooltipContext context, @NotNull List<Component> tooltip,
          @NotNull TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        GunAmmoType type = GunState.getAmmoType(stack);
        tooltip.add((type == null ? Component.translatable("tooltip.mekanismarmory.magazine_empty")
              : Component.translatable("tooltip.mekanismarmory.magazine_ammo", type.text())).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.mekanismarmory.magazine_rounds", GunState.getRounds(stack), CAPACITY)
              .withStyle(ChatFormatting.GRAY));
    }

    @Override
    public boolean isBarVisible(@NotNull ItemStack stack) {
        return GunState.getRounds(stack) > 0;
    }

    @Override
    public int getBarWidth(@NotNull ItemStack stack) {
        return Math.round(13.0F * GunState.getRounds(stack) / CAPACITY);
    }

    @Override
    public int getBarColor(@NotNull ItemStack stack) {
        return 0x3FC1C9;
    }
}
