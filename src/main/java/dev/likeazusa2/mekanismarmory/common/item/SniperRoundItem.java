package dev.likeazusa2.mekanismarmory.common.item;

import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperShotSpec;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponDamageText;
import java.util.List;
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
        tooltip.add(ammoType == SniperAmmoType.NULLPOINT ? WeaponDamageText.nullpoint() : WeaponDamageText.direct(SniperShotSpec.BASE_DAMAGE));
    }
}
