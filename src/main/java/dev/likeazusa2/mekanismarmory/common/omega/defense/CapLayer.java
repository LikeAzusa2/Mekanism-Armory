package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules.Kind;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;

/**
 * Event Horizon damage cap layer (chest, max 3).
 *
 * <p>The native {@code damage_cap} selector is {OFF, 80, 40, 20} in that deliberately inverted order; a non-{@code OFF}
 * selection clamps one incoming hit to the selected value. Activating the cap on a hit is fully prepaid once per hit at
 * {@code 8/16/32 MJ} for the {@code 80/40/20} tier, independent of the separately selected {@code shield_capacity}.
 *
 * <p>The cap is only ever paid for and applied where it really saves damage: a hit at or below the cap, an unaffordable tier
 * payment and an {@code OFF} selection all leave the damage untouched and cost nothing. The payment goes through the shared
 * {@link DefensePlan} of the hit, so it cannot eat the anchor reservation or energy a later layer was going to use.
 */
final class CapLayer {

    private static final String DAMAGE_CAP = "damage_cap";

    private CapLayer() {
    }

    /** Applies the cap layer, paying the tier cost when it really reduces the hit. */
    static float absorb(LivingEntity entity, DamageSource source, float amount, long reserve, DefensePlan plan) {
        if (amount <= 0.0F) {
            return amount;
        }
        int cap = selectedCap(entity);
        if (cap <= 0 || amount <= cap) {
            return amount;
        }
        long cost = activationCost(cap);
        if (cost <= 0L) {
            return amount;
        }
        if (!plan.canPay(cost)) {
            return amount;
        }
        if (!plan.pay(entity, EquipmentSlot.CHEST, cost)) {
            return amount;
        }
        return cap;
    }

    /** {@return the residual after the cap without spending energy}. */
    static float simulate(LivingEntity entity, DamageSource source, float amount, DefensePlan plan) {
        if (amount <= 0.0F) {
            return amount;
        }
        int cap = selectedCap(entity);
        if (cap <= 0 || amount <= cap) {
            return amount;
        }
        long cost = activationCost(cap);
        if (cost <= 0L || !plan.canPay(cost)) {
            return amount;
        }
        plan.charge(cost);
        return cap;
    }

    /** {@return the selected damage cap value, or 0 for OFF / disabled / missing}. */
    private static int selectedCap(LivingEntity entity) {
        if (OmegaDefense.installedCount(entity, Kind.EVENT_HORIZON) <= 0) {
            return 0;
        }
        double selected = OmegaDefense.number(entity, Kind.EVENT_HORIZON, DAMAGE_CAP);
        if (!(selected > 0.0D) || !Double.isFinite(selected)) {
            return 0;
        }
        return (int) Math.round(selected);
    }

    /** {@return the full prepaid activation cost of the selected cap tier in Joules}. */
    static long activationCost(int cap) {
        return switch (cap) {
            case 80 -> 8_000_000L;
            case 40 -> 16_000_000L;
            case 20 -> 32_000_000L;
            default -> 0L;
        };
    }
}