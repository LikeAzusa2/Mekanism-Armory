package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules.Kind;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;

/**
 * Phase Isolation damage layer (legs, max 3).
 *
 * <h2>Selection</h2>
 * The native {@code isolation_percent} selector is the fraction of an incoming hit the phase field can save. The four independent
 * toggles {@code phase_armor}, {@code phase_magic}, {@code phase_direct} and {@code phase_max_health} gate the field:
 * <ul>
 *     <li>{@code phase_armor}: damage that is not armor-bypassing,</li>
 *     <li>{@code phase_magic}: magic damage,</li>
 *     <li>{@code phase_direct}: damage that bypasses armor and is not magic (void, starvation, direct writes),</li>
 *     <li>{@code phase_max_health}: the separate maximum-health protection of {@link PhaseMaxHealthGuard}.</li>
 * </ul>
 * If no enabled category matches the source, the field saves nothing for this hit. The max-health toggle never widens the
 * ordinary damage selection: it only arms the attribute guard of that same module.
 *
 * <h2>Price and budget</h2>
 * Each actually saved point costs {@value OmegaDefense#PHASE_ENERGY_PER_POINT} J, rounded up to whole Joules for the saved
 * fraction. The payment is one atomic all-or-nothing extraction from the real current containers of the {@code LEGS} share
 * chain, and the shared {@link DefensePlan} keeps it inside the budget the anchor reservation leaves. A hit whose full isolation
 * is affordable is saved in full; a hit that exceeds the budget is saved exactly by the affordable fraction and never more.
 */
final class PhaseLayer {

    private static final String ISOLATION_PERCENT = "isolation_percent";
    private static final String PHASE_ARMOR = "phase_armor";
    private static final String PHASE_MAGIC = "phase_magic";
    private static final String PHASE_DIRECT = "phase_direct";

    private PhaseLayer() {
    }

    /**
     * Applies the phase layer and returns the residual damage.
     *
     * @param entity wearer
     * @param source damage source of the hit
     * @param amount damage that reaches this layer
     * @param plan   shared energy budget of this hit
     */
    static float absorb(LivingEntity entity, DamageSource source, float amount, DefensePlan plan) {
        if (amount <= 0.0F) {
            return amount;
        }
        double fraction = isolationFraction(entity, source);
        if (fraction <= 0.0D) {
            return amount;
        }
        double desired = amount * fraction;
        double saved = plan.affordablePoints(EquipmentSlot.LEGS, desired, OmegaDefense.PHASE_ENERGY_PER_POINT);
        if (!(saved > 0.0D)) {
            return amount;
        }
        long cost = (long) Math.ceil(saved * (double) OmegaDefense.PHASE_ENERGY_PER_POINT);
        if (cost <= 0L) {
            return amount;
        }
        if (!plan.pay(entity, EquipmentSlot.LEGS, cost)) {
            return amount;
        }
        return (float) Math.max(0.0D, amount - saved);
    }

    /** {@return the residual after the phase layer, drawing exactly what it could afford from the shared budget}. */
    static float simulate(LivingEntity entity, DamageSource source, float amount, DefensePlan plan) {
        if (amount <= 0.0F) {
            return amount;
        }
        double fraction = isolationFraction(entity, source);
        if (fraction <= 0.0D) {
            return amount;
        }
        double desired = amount * fraction;
        double saved = plan.affordablePoints(EquipmentSlot.LEGS, desired, OmegaDefense.PHASE_ENERGY_PER_POINT);
        if (!(saved > 0.0D)) {
            return amount;
        }
        long cost = (long) Math.ceil(saved * (double) OmegaDefense.PHASE_ENERGY_PER_POINT);
        if (cost <= 0L) {
            return amount;
        }
        plan.charge(EquipmentSlot.LEGS, cost);
        return (float) Math.max(0.0D, amount - saved);
    }

    /**
     * {@return the isolation fraction of a direct non-damage health write, or 0 when the field is off}.
     *
     * <p>A direct write has no damage source, so it belongs to the {@code phase_direct} category only.
     */
    static double directFraction(LivingEntity entity) {
        if (OmegaDefense.installedCount(entity, Kind.PHASE_ISOLATION) <= 0) {
            return 0.0D;
        }
        if (!OmegaDefense.flag(entity, Kind.PHASE_ISOLATION, PHASE_DIRECT)) {
            return 0.0D;
        }
        double percent = OmegaDefense.number(entity, Kind.PHASE_ISOLATION, ISOLATION_PERCENT);
        if (!(percent > 0.0D) || !Double.isFinite(percent)) {
            return 0.0D;
        }
        return Math.min(1.0D, percent / 100.0D);
    }

    /** {@return the isolation fraction that applies to this source, or 0 if no enabled category matches}. */
    private static double isolationFraction(LivingEntity entity, DamageSource source) {
        if (OmegaDefense.installedCount(entity, Kind.PHASE_ISOLATION) <= 0) {
            return 0.0D;
        }
        if (!categoryEnabled(entity, source)) {
            return 0.0D;
        }
        double percent = OmegaDefense.number(entity, Kind.PHASE_ISOLATION, ISOLATION_PERCENT);
        if (!(percent > 0.0D) || !Double.isFinite(percent)) {
            return 0.0D;
        }
        return Math.min(1.0D, percent / 100.0D);
    }

    /** {@return whether an enabled phase category matches this damage source}. */
    private static boolean categoryEnabled(LivingEntity entity, DamageSource source) {
        boolean magic = source.is(DamageTypeTags.WITCH_RESISTANT_TO);
        boolean bypassesArmor = source.is(DamageTypeTags.BYPASSES_ARMOR);
        if (magic) {
            return OmegaDefense.flag(entity, Kind.PHASE_ISOLATION, PHASE_MAGIC);
        }
        if (bypassesArmor) {
            return OmegaDefense.flag(entity, Kind.PHASE_ISOLATION, PHASE_DIRECT);
        }
        return OmegaDefense.flag(entity, Kind.PHASE_ISOLATION, PHASE_ARMOR);
    }
}
