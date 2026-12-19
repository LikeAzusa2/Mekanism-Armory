package dev.likeazusa2.mekanismarmory.common.weapon;

import dev.likeazusa2.mekanismarmory.common.entity.StarPulse;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunShotSpec;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.module.KineticFiringUnit;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperShotSpec;
import java.math.BigDecimal;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/** Shared by the item tooltip and JEI. Loose rounds have no host stack to supply a module tier. */
public final class WeaponDamageText {
    private WeaponDamageText() {
    }

    private static Component line(String key, Object... values) {
        return Component.translatable("tooltip.mekanismarmory.damage." + key, values).withStyle(ChatFormatting.GRAY);
    }

    private static String number(float value) {
        return new BigDecimal(Float.toString(value)).stripTrailingZeros().toPlainString();
    }

    public static Component direct(float damage) {
        return line("direct", number(damage));
    }

    public static Component rifle(ItemStack stack) {
        GunShotSpec shot = GunShotSpec.forStack(stack, GunState.getMode(stack));
        if (shot == null) return direct(0);
        if (shot.blastDamage() > 0) return line("explosive", number(shot.damage()), number(shot.blastDamage()));
        if (shot.burnDamagePerSecond() > 0) return line("acid", number(shot.damage()), shot.burnDamagePerSecond());
        if (shot.mode() == GunMode.RADIATION && shot.damage() == 0) return line("radiation");
        return direct(shot.damage());
    }

    public static Component rifleRound(GunMode mode) {
        int max = KineticFiringUnit.MAX_STACK_SIZE;
        String damage = KineticFiringUnit.directDamage(1, mode) + "–" + KineticFiringUnit.directDamage(max, mode);
        if (mode != GunMode.EXPLOSIVE) return line("direct", damage);
        return line("explosive", damage, KineticFiringUnit.centreBlastDamage(1, mode) + "–" + KineticFiringUnit.centreBlastDamage(max, mode));
    }

    public static Component pistol(int bonus) {
        return line("pulse", StarPulse.DIRECT_DAMAGE, StarPulse.MARKED_DAMAGE + bonus);
    }

    public static Component sniper(ItemStack stack) {
        SniperShotSpec shot = SniperShotSpec.forStack(stack);
        return shot.ammoType() == SniperAmmoType.NULLPOINT ? nullpoint() : direct(shot.damage());
    }

    public static Component nullpoint() {
        // Nullpoint attempts a native death, its shot quote has no numeric damage.
        return line("nullpoint");
    }
}
