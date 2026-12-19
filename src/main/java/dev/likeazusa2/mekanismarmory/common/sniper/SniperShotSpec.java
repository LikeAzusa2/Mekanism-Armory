package dev.likeazusa2.mekanismarmory.common.sniper;

import dev.likeazusa2.mekanismarmory.common.module.ElectromagneticAccelerationUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperModules;
import mekanism.api.gear.IModule;
import mekanism.api.gear.IModuleHelper;
import net.minecraft.world.item.ItemStack;

/** Immutable release-time quote. The larger normalized upgrade share pays the shared surcharge. */
public record SniperShotSpec(float damage, double penetration, long energyCost, int recoveryTicks, SniperAmmoType ammoType) {
    public static final int CHARGE_TICKS = 30;
    public static final int RANGE = 256;
    public static final double SPEED = 96.0D;
    public static final double NULLPOINT_SPEED = 64.0D;

    public static double speed(SniperAmmoType ammo) {
        return ammo == SniperAmmoType.NULLPOINT ? NULLPOINT_SPEED : SPEED;
    }
    public static final int BASE_DAMAGE = 80;
    public static final long BASE_ENERGY = 2_000_000L;
    public static final int BASE_RECOVERY_TICKS = 30;
    public static final long NULLPOINT_ENERGY = 8_000_000L;
    public static final int NULLPOINT_RECOVERY_TICKS = 40;

    public SniperShotSpec(float damage, double penetration, long energyCost, int recoveryTicks) {
        this(damage, penetration, energyCost, recoveryTicks, SniperAmmoType.STARPIERCER);
    }

    public SniperShotSpec {
        if (ammoType == null || !Float.isFinite(damage) || damage <= 0 || damage > 160 || !Double.isFinite(penetration) || penetration < 0 || penetration > 1
              || energyCost < BASE_ENERGY || energyCost > 8_000_000L || recoveryTicks < 30 || recoveryTicks > 40) {
            throw new IllegalArgumentException("Invalid sniper shot quote");
        }
        if (ammoType == SniperAmmoType.NULLPOINT && (energyCost != NULLPOINT_ENERGY || recoveryTicks != NULLPOINT_RECOVERY_TICKS)) {
            throw new IllegalArgumentException("Nullpoint has a fixed release quote");
        }
    }

    public static SniperShotSpec forStack(ItemStack stack) {
        if (SniperState.getAmmoType(stack) == SniperAmmoType.NULLPOINT) {
            // Damage/penetration are inert for a direct native death; no acceleration surcharge is applicable.
            return new SniperShotSpec(80, 0, NULLPOINT_ENERGY, NULLPOINT_RECOVERY_TICKS, SniperAmmoType.NULLPOINT);
        }
        IModule<ElectromagneticAccelerationUnit> module = IModuleHelper.INSTANCE.getIfEnabled(stack,
              ArmorySniperModules.ELECTROMAGNETIC_ACCELERATION_UNIT);
        if (module == null) {
            return new SniperShotSpec(BASE_DAMAGE, 0.75D, BASE_ENERGY, BASE_RECOVERY_TICKS);
        }
        int count = module.getInstalledCount();
        int maxDamage = ElectromagneticAccelerationUnit.maximumDamage(count);
        int maxPenetration = ElectromagneticAccelerationUnit.maximumPenetration(count);
        int damage = ElectromagneticAccelerationUnit.clampDamage(count, module.getCustomInstance().getDamage()).getDamage();
        int penetration = ElectromagneticAccelerationUnit.clampPenetration(count, module.getCustomInstance().getPenetration()).getPercent();
        if (count < 1 || count > ElectromagneticAccelerationUnit.MAX_STACK_SIZE || damage == BASE_DAMAGE && penetration == 75) {
            return new SniperShotSpec(BASE_DAMAGE, 0.75D, BASE_ENERGY, BASE_RECOVERY_TICKS);
        }
        long numerator = damage - BASE_DAMAGE;
        long denominator = maxDamage - BASE_DAMAGE;
        if ((long) (penetration - 75) * denominator > numerator * (maxPenetration - 75)) {
            numerator = penetration - 75;
            denominator = maxPenetration - 75;
        }
        long fullEnergy = 2_000_000L + 2_000_000L * count;
        long surcharge = ceilDiv((fullEnergy - BASE_ENERGY) * numerator, denominator);
        long energy = BASE_ENERGY + surcharge;
        int recovery = BASE_RECOVERY_TICKS + (int) ceilDiv(10L * surcharge, 6_000_000L);
        return new SniperShotSpec(damage, penetration / 100.0D, energy, recovery);
    }

    private static long ceilDiv(long numerator, long denominator) {
        return (numerator + denominator - 1) / denominator;
    }
}
