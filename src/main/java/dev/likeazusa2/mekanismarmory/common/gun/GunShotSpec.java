package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.common.module.ChemicalSprayingUnit;
import dev.likeazusa2.mekanismarmory.common.module.KineticFiringUnit;
import dev.likeazusa2.mekanismarmory.common.module.LaserAmplificationUnit;
import dev.likeazusa2.mekanismarmory.common.module.RadiationProjectionUnit;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * Complete, immutable quote of one rifle shot: every gameplay number of the outgoing shot plus its price and its firing
 * interval.
 *
 * <p>A quote is produced once, <em>before</em> anything is paid, by {@link #forStack}. The firing pipeline keeps the one quote
 * for the whole shot, so a Module Tweaker edit, a unit removal or a weapon swap that happens after the quote can never change
 * the shot that is already paid for; the next shot reads the modules again. No later stage of a shot re-reads a module.
 *
 * <p>Physical rounds retain their tier damage and per-round prices. The ordinary/AP cadence is exact in seventeenths
 * of a tick; explosive cadence is five ticks. Acid quotes one prepaid two-tick volume with contact damage equal to one
 * fifth of the old ten-tick budget, plus independent snapshotted corrosion and burn. Shared acid prices use the largest
 * normalized active effect, then divide the old tier price by five and round upward. Radiation beams also receive the
 * configured laser-amplifier damage and its per-point energy surcharge, while preserving their independent dose/material cost.
 *
 * @param mode          the mode this shot is fired in
 * @param damage        the direct damage of this shot in HP; radiation beams use the selected laser-amplifier bonus (zero
 *                      when that unit is absent, disabled or set to zero), while their dose is carried by
 *                      {@link #materialCost()} (one mB of spent nuclear waste per 10 mSv, so {@code dose = materialCost * 10})
 * @param penetration   the armor penetration fraction in {@code [0, 1]} of this hit; only an {@link GunMode#ARMOR_PIERCING}
 *                      round carries the selected fraction, every other mode (including {@link GunMode#NORMAL} and
 *                      {@link GunMode#EXPLOSIVE}) is exactly {@code 0}
 * @param blastRadius   the explosive splash radius in blocks, {@code 0} for no splash
 * @param corrosion     the armor reduction in armor points, {@code 0} for no corrosion
 * @param range         the authoritative reach of this shot in blocks
 * @param energyCost    the energy of one shot in Joules, {@code 0} for a free shot
 * @param materialCost  the consumed material of one shot (rounds, or mB for the canister modes), {@code 0} for a free shot
 * @param intervalTicks the minimum number of ticks between two shots of this weapon
 */
public record GunShotSpec(GunMode mode, float damage, double penetration, float blastRadius, int corrosion, double range,
                          long energyCost, int materialCost, int intervalTicks, int intervalUnits, int burnDamagePerSecond) {

    public GunShotSpec(GunMode mode, float damage, double penetration, float blastRadius, int corrosion, double range,
          long energyCost, int materialCost, int intervalTicks) {
        this(mode, damage, penetration, blastRadius, corrosion, range, energyCost, materialCost, intervalTicks,
              intervalTicks * GunCadence.UNITS_PER_TICK, 0);
    }

    /**
     * Damage of the built-in laser before any amplification.
     */
    public static final float BASE_LASER_DAMAGE = LaserAmplificationUnit.BASE_LASER_DAMAGE;

    /**
     * Reach of the laser beam in blocks.
     */
    public static final double LASER_RANGE = 64.0D;

    /**
     * Minimum interval between two laser shots in ticks.
     */
    public static final int LASER_INTERVAL_TICKS = 1;
    // Spread the previous five-tick output and charge over independent samples.
    private static final int LASER_BUDGET_TICKS = 5;

    /**
     * Reach of the radiation beam in blocks.
     */
    public static final double RADIATION_RANGE = RadiationProjectionUnit.BEAM_RANGE;

    /**
     * Minimum interval between two radiation shots in ticks.
     */
    public static final int RADIATION_INTERVAL_TICKS = RadiationProjectionUnit.SHOT_INTERVAL_TICKS;

    /**
     * Reach of a kinetic projectile in blocks.
     */
    public static final double KINETIC_RANGE = KineticFiringUnit.PROJECTILE_RANGE;

    /**
     * Minimum interval between two acid shots in ticks.
     */
    public static final int ACID_INTERVAL_TICKS = ChemicalSprayingUnit.SHOT_INTERVAL_TICKS;

    public GunShotSpec {
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        if (!(damage >= 0.0F) || !Float.isFinite(damage)) {
            throw new IllegalArgumentException("damage must be finite and non-negative");
        }
        if (!(penetration >= 0.0D) || !(penetration <= 1.0D)) {
            throw new IllegalArgumentException("penetration must be within [0, 1]");
        }
        if (!(blastRadius >= 0.0F) || !Float.isFinite(blastRadius)) {
            throw new IllegalArgumentException("blastRadius must be finite and non-negative");
        }
        if (corrosion < 0) {
            throw new IllegalArgumentException("corrosion must be non-negative");
        }
        if (!(range > 0.0D) || !Double.isFinite(range)) {
            throw new IllegalArgumentException("range must be finite and positive");
        }
        if (energyCost < 0L) {
            throw new IllegalArgumentException("energyCost must be non-negative");
        }
        if (materialCost < 0) {
            throw new IllegalArgumentException("materialCost must be non-negative");
        }
        if (intervalTicks < 1) {
            throw new IllegalArgumentException("intervalTicks must be positive");
        }
        if (intervalUnits < GunCadence.UNITS_PER_TICK || burnDamagePerSecond < 0 || burnDamagePerSecond > 4) {
            throw new IllegalArgumentException("invalid precise interval or acid burn");
        }
    }

    /**
     * Quotes one shot of the given mode for this exact weapon stack.
     *
     * <p>The mode is checked against {@link GunModules#isModeAvailable(ItemStack, GunMode)} first, so a mode whose unit is
     * missing, disabled or selected to zero is rejected instead of being priced. Every tunable is then read exactly once from
     * the current native module container of the stack; the returned record is the complete snapshot of the shot.
     *
     * @param stack weapon stack, never empty in production
     * @param mode  requested firing mode
     *
     * @return the complete quote of one shot, or {@code null} when the mode cannot be fired with this weapon
     */
    @Nullable
    public static GunShotSpec forStack(ItemStack stack, GunMode mode) {
        if (stack == null || stack.isEmpty() || mode == null || !GunModules.isModeAvailable(stack, mode)) {
            return null;
        }
        return switch (mode) {
            case LASER -> laser(stack);
            case RADIATION -> radiation(stack);
            case NORMAL, ARMOR_PIERCING, EXPLOSIVE -> kinetic(stack, mode);
            case ACID -> acid(stack);
        };
    }

    /**
     * {@return the price of the built-in laser with the currently selected upgrade bonus, which is never below the base price}.
     *
     * @param stack weapon stack
     */
    public static GunShotSpec laser(ItemStack stack) {
        int bonus = Math.max(0, GunModules.laserBonus(stack));
        int damage = LaserAmplificationUnit.BASE_LASER_DAMAGE + bonus;
        long cost = LaserAmplificationUnit.BASE_LASER_ENERGY + LaserAmplificationUnit.ENERGY_PER_BONUS_DAMAGE * bonus;
        return new GunShotSpec(GunMode.LASER, (float) damage / LASER_BUDGET_TICKS, 0.0D, 0.0F, 0, LASER_RANGE,
              cost / LASER_BUDGET_TICKS, 0, LASER_INTERVAL_TICKS);
    }

    /**
     * {@return the price of one radiation beam with the currently selected dose, or {@code null} for a zero (unavailable)
     * dose}.
     *
     * @param stack weapon stack
     */
    @Nullable
    public static GunShotSpec radiation(ItemStack stack) {
        int dose = GunModules.radiationDoseMillisieverts(stack);
        if (dose <= 0) {
            return null;
        }
        //Every 10 mSv costs 100,000 J and 1 mB of spent nuclear waste; a dose is always a multiple of 10 mSv. The number of
        //charge steps is computed in exact integer arithmetic, so no floating rounding can ever change the price.
        int steps = Math.ceilDiv(dose, RadiationProjectionUnit.MILLISIEVERTS_PER_CHARGE_STEP);
        long energy = RadiationProjectionUnit.ENERGY_PER_CHARGE_STEP * (long) steps;
        int waste = RadiationProjectionUnit.WASTE_PER_CHARGE_STEP * steps;
        if (energy <= 0L || waste <= 0) {
            //A positive dose always costs something; a quote that claims otherwise would be a free radiation beam
            return null;
        }
        //Laser amplification adds the same configured direct damage to radiation beams. Its energy surcharge is independent
        //of dose, while the dose still exclusively determines spent nuclear waste and the radiation-unit energy price.
        int bonusDamage = Math.max(0, GunModules.laserBonus(stack));
        energy += LaserAmplificationUnit.ENERGY_PER_BONUS_DAMAGE * bonusDamage;
        return new GunShotSpec(GunMode.RADIATION, bonusDamage, 0.0D, 0.0F, 0, RADIATION_RANGE, energy, waste,
              RADIATION_INTERVAL_TICKS);
    }

    /**
     * {@return the complete quote of one kinetic round of the given mode at the installed kinetic tier, or {@code null} while
     * the tier, the damage or the price is not a real kinetic tier}.
     *
     * @param stack weapon stack
     * @param mode  {@link GunMode#NORMAL}, {@link GunMode#ARMOR_PIERCING} or {@link GunMode#EXPLOSIVE}
     */
    @Nullable
    public static GunShotSpec kinetic(ItemStack stack, GunMode mode) {
        if (!KineticFiringUnit.isKineticMode(mode)) {
            return null;
        }
        int tier = GunModules.kineticTier(stack);
        if (tier <= 0) {
            return null;
        }
        int damage = KineticFiringUnit.directDamage(tier, mode);
        long energy = KineticFiringUnit.shotEnergy(tier, mode);
        if (damage <= 0 || energy <= 0L) {
            return null;
        }
        //Only the armor-piercing round carries the selected penetration fraction. NORMAL and EXPLOSIVE (and any other kinetic
        //mode) never pierce: they keep the full native armor/toughness reduction, so their quote is always zero penetration.
        double penetration = mode == GunMode.ARMOR_PIERCING ? clampFraction(GunModules.penetration(stack)) : 0.0D;
        //The blast radius is read for every kinetic mode, but only the explosive round of a configured radius splashes
        float blastRadius = mode == GunMode.EXPLOSIVE ? Math.max(0, GunModules.blastRadius(stack)) : 0.0F;
        int units = mode == GunMode.EXPLOSIVE ? 85 : GunModules.kineticIntervalUnits(stack);
        int interval = Math.ceilDiv(units, GunCadence.UNITS_PER_TICK);
        return new GunShotSpec(mode, damage, penetration, blastRadius, 0, KINETIC_RANGE, energy, 1, interval, units, 0);
    }

    /**
     * {@return the complete quote of one acid spray at the installed chemical tier, or {@code null} while the unit is missing,
     * disabled or has all three sub-effects at zero (which is free and inert, i.e. not a shot)}.
     *
     * @param stack weapon stack
     */
    @Nullable
    public static GunShotSpec acid(ItemStack stack) {
        int tier = GunModules.acidTier(stack);
        if (tier <= 0) {
            return null;
        }
        int damage = Math.max(0, GunModules.acidDamage(stack));
        int armor = Math.max(0, GunModules.acidArmorReduction(stack));
        int burn = GunModules.acidBurnDamage(stack);
        if (damage <= 0 && armor <= 0 && burn <= 0) {
            return null;
        }
        double ratio = ChemicalSprayingUnit.effectRatio(tier, ChemicalSprayingUnit.ShotDamage.byDamage(damage),
              ChemicalSprayingUnit.ArmorReduction.byArmorPoints(armor), burn > 0, burn);
        if (!(ratio > 0.0D)) {
            return null;
        }
        long energy = ChemicalSprayingUnit.pulseEnergyCost(tier, ChemicalSprayingUnit.ShotDamage.byDamage(damage),
              ChemicalSprayingUnit.ArmorReduction.byArmorPoints(armor), burn > 0, burn);
        int material = ChemicalSprayingUnit.pulseAcidCost(tier, ChemicalSprayingUnit.ShotDamage.byDamage(damage),
              ChemicalSprayingUnit.ArmorReduction.byArmorPoints(armor), burn > 0, burn);
        if (energy <= 0L || material <= 0) {
            //Every positive acid sub-effect is paid for; an unpriced shot would be a free acid spray
            return null;
        }
        int range = GunModules.acidRange(stack);
        if (range <= 0) {
            //The range is always a positive cap of the installed count; without it there is no stream to fire
            return null;
        }
        return new GunShotSpec(GunMode.ACID, damage / 5.0F, 0.0D, 0.0F, armor, range, energy, material, ACID_INTERVAL_TICKS,
              ACID_INTERVAL_TICKS * GunCadence.UNITS_PER_TICK, burn);
    }

    /**
     * {@return whether this shot is served by the canister (chemical) resource slot instead of the magazine slot}.
     */
    public boolean usesCanister() {
        return mode == GunMode.RADIATION || mode == GunMode.ACID;
    }

    /**
     * {@return whether this shot is free, i.e. has neither an energy nor a material price}.
     */
    public boolean isFree() {
        return energyCost == 0L && materialCost == 0;
    }

    /**
     * {@return the explosive centre blast damage of this shot, which is {@code direct * 1.5} and {@code 0} for a non-explosive
     * shot}.
     */
    public float blastDamage() {
        return mode == GunMode.EXPLOSIVE && blastRadius > 0.0F ? damage * GunDamage.EXPLOSIVE_SPLASH_MULTIPLIER : 0.0F;
    }

    private static double clampFraction(double value) {
        if (!(value > 0.0D) || !Double.isFinite(value)) {
            return 0.0D;
        }
        return Math.min(1.0D, value);
    }
}
