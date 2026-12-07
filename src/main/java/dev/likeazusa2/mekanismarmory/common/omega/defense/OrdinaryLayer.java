package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Omega ordinary armor energy absorption.
 *
 * <p>This is the Omega armor's own energy absorption and replaces the native Meka absorption for the Omega pieces only: the
 * narrow {@code OmegaNativeAbsorptionMixin} suppresses only the ordinary absorption field of Omega pieces inside
 * {@code ItemMekaSuitArmor#getDamageAbsorbed}. Native module-specific absorption remains available. Ordinary Meka pieces keep
 * their own ratio, price and module behavior; the Omega shares then use that native pass's same input damage and live budget.
 *
 * <h2>Shares</h2>
 * Each worn Omega piece absorbs its own share of the damage that reaches this layer - helmet {@code 15%}, chest {@code 40%},
 * legs {@code 30%}, boots {@code 15%} - at {@value OmegaDefense#ORDINARY_ENERGY_PER_POINT} J per actually absorbed point, paid
 * from that piece's share chain. Every share is computed against the same post-shield input, capped by the residual after
 * already-paid native and Omega absorption, so the shares add without absorbing any point twice.
 *
 * <p>A piece that cannot pay for its full share absorbs only the fraction it can really pay for and the rest passes to the next
 * piece; a piece with no energy absorbs nothing and costs nothing. This layer never draws the anchor reservation of the hit,
 * which is why the shared {@link DefensePlan} of the hit is the budget authority here as well.
 */
final class OrdinaryLayer {

    private OrdinaryLayer() {
    }

    /**
     * Applies the Omega ordinary absorption and returns the residual damage.
     *
     * @param entity wearer
     * @param amount damage that reaches this layer
     * @param plan   shared energy budget of this hit
     */
    static float absorb(LivingEntity entity, DamageSource source, float amount, DefensePlan plan) {
        return absorb(entity, source, amount, amount, plan);
    }

    static float absorb(LivingEntity entity, DamageSource source, float amount, float residual, DefensePlan plan) {
        float ratio = supportedRatio(entity, source);
        if (amount <= 0.0F) {
            return amount;
        }
        float remaining = residual;
        for (EquipmentSlot slot : OmegaArmorItem.ARMOR_SLOTS) {
            if (remaining <= 0.0F) {
                break;
            }
            ItemStack stack = entity.getItemBySlot(slot);
            if (!(stack.getItem() instanceof OmegaArmorItem armor)) {
                continue;
            }
            float share = armor.absorptionShare();
            if (!(share > 0.0F)) {
                continue;
            }
            double desired = Math.min(remaining, amount * share * ratio);
            double saved = plan.affordablePoints(slot, desired, OmegaDefense.ORDINARY_ENERGY_PER_POINT);
            if (!(saved > 0.0D)) {
                continue;
            }
            long cost = (long) Math.ceil(saved * (double) OmegaDefense.ORDINARY_ENERGY_PER_POINT);
            if (cost <= 0L) {
                continue;
            }
            if (!plan.pay(entity, slot, cost)) {
                continue;
            }
            remaining = (float) Math.max(0.0D, remaining - saved);
        }
        return remaining;
    }

    /** {@return the residual after the ordinary layer, drawing exactly what it could afford from the shared budget}. */
    static float simulate(LivingEntity entity, DamageSource source, float amount, DefensePlan plan) {
        float ratio = supportedRatio(entity, source);
        if (amount <= 0.0F) {
            return amount;
        }
        float remaining = amount;
        for (EquipmentSlot slot : OmegaArmorItem.ARMOR_SLOTS) {
            if (remaining <= 0.0F) {
                break;
            }
            ItemStack stack = entity.getItemBySlot(slot);
            if (!(stack.getItem() instanceof OmegaArmorItem armor)) {
                continue;
            }
            float share = armor.absorptionShare();
            if (!(share > 0.0F)) {
                continue;
            }
            double saved = plan.affordablePoints(slot, Math.min(remaining, amount * share * ratio), OmegaDefense.ORDINARY_ENERGY_PER_POINT);
            if (!(saved > 0.0D)) {
                continue;
            }
            long cost = (long) Math.ceil(saved * (double) OmegaDefense.ORDINARY_ENERGY_PER_POINT);
            if (cost <= 0L) {
                continue;
            }
            plan.charge(slot, cost);
            remaining = (float) Math.max(0.0D, remaining - saved);
        }
        return remaining;
    }

    private static float supportedRatio(LivingEntity entity, DamageSource source) {
        if (source == null || source.is(net.neoforged.neoforge.common.Tags.DamageTypes.IS_TECHNICAL)
              || source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR)
              && !source.is(mekanism.api.MekanismAPITags.DamageTypes.MEKASUIT_ALWAYS_SUPPORTED)) return 0;
        var mapped = mekanism.api.datamaps.IMekanismDataMapTypes.INSTANCE.getMekaSuitAbsorption(entity.registryAccess(), source.typeHolder());
        return mapped == null ? mekanism.common.config.MekanismConfig.gear.mekaSuitUnspecifiedDamageRatio.get() : mapped.absorption();
    }
}
