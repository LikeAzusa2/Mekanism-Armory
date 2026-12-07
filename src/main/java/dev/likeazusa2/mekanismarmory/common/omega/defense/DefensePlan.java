package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import java.util.EnumMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;

/**
 * Simulation and spend ledger of one hit.
 *
 * <p>Every saving layer draws from this plan instead of counting the live containers again, so no two layers can spend the same
 * Joules. Each armor slot keeps its own balance (a lone legs or boots piece pays from itself) and, on an exact full set, the
 * balance of a layer's origin slot also includes the shared chain, in the same order {@link OmegaEnergy} really extracts.
 *
 * <p>The anchor price is <em>reserved</em> before the saving layers run: the reservation is not a payment, it only hides that
 * part of the budget from the layers that cannot prevent the hit. The anchor itself is charged later, by the final lethal health
 * write or the death/removal route, and only if that final result is really lethal. A hit the saving layers turn into a
 * nonlethal result leaves both the reservation and the wearer's energy untouched.
 */
final class DefensePlan {
    private final EnumMap<EquipmentSlot, Long> balances = new EnumMap<>(EquipmentSlot.class);
    private final EnumMap<EquipmentSlot, Long> reserved = new EnumMap<>(EquipmentSlot.class);
    private final boolean shared;

    private DefensePlan(LivingEntity entity) {
        shared = entity != null && OmegaArmorItem.fullSet(entity);
        for (EquipmentSlot slot : OmegaArmorItem.ARMOR_SLOTS) {
            balances.put(slot, entity == null ? 0L : OmegaEnergy.available(entity, slot, false));
        }
    }

    static DefensePlan forHit(LivingEntity entity) {
        return new DefensePlan(entity);
    }

    boolean shared() {
        return shared;
    }

    void refresh(LivingEntity entity) {
        for (EquipmentSlot slot : OmegaArmorItem.ARMOR_SLOTS) {
            balances.computeIfPresent(slot, (ignored, planned) -> Math.min(planned, OmegaEnergy.available(entity, slot, false)));
        }
    }

    private List<EquipmentSlot> chain(EquipmentSlot origin) {
        List<EquipmentSlot> slots = new ArrayList<>(4);
        slots.add(origin);
        if (shared) {
            for (EquipmentSlot slot : OmegaEnergy.ORDER) {
                if (slot != origin) {
                    slots.add(slot);
                }
            }
        }
        return slots;
    }

    private long available(EquipmentSlot origin) {
        long total = 0L;
        for (EquipmentSlot slot : chain(origin)) {
            long value = Math.max(0L, balances.getOrDefault(slot, 0L) - reserved.getOrDefault(slot, 0L));
            total = value > Long.MAX_VALUE - total ? Long.MAX_VALUE : total + value;
        }
        return total;
    }

    boolean canPay(long cost) {
        return canPay(EquipmentSlot.CHEST, cost);
    }

    boolean canPay(EquipmentSlot slot, long cost) {
        return cost >= 0L && available(slot) >= cost;
    }

    /**
     * Hides {@code cost} Joules of this origin's chain from the saving layers without extracting anything.
     *
     * @return {@code true} if the whole amount could be reserved
     */
    boolean reserve(EquipmentSlot origin, long cost) {
        if (cost <= 0L) {
            return true;
        }
        if (!canPay(origin, cost)) {
            return false;
        }
        long remaining = cost;
        for (EquipmentSlot slot : chain(origin)) {
            long free = Math.max(0L, balances.getOrDefault(slot, 0L) - reserved.getOrDefault(slot, 0L));
            long take = Math.min(free, remaining);
            if (take > 0L) {
                reserved.merge(slot, take, Long::sum);
                remaining -= take;
            }
            if (remaining <= 0L) {
                break;
            }
        }
        return remaining <= 0L;
    }

    void charge(long cost) {
        charge(EquipmentSlot.CHEST, cost);
    }

    void charge(EquipmentSlot origin, long cost) {
        long remaining = cost;
        for (EquipmentSlot slot : chain(origin)) {
            long before = balances.getOrDefault(slot, 0L);
            long used = Math.min(before, remaining);
            balances.put(slot, before - used);
            remaining -= used;
            if (remaining <= 0L) {
                break;
            }
        }
    }

    /**
     * Pays exactly {@code cost} Joules of this origin's chain out of the <em>unreserved</em> energy only.
     *
     * <p>Each slot is extracted on its own with a non-shared all-or-nothing payment, so a chain-wide payment can never reach
     * energy that was reserved for the anchor even when the origin slot itself holds the reservation. A short extraction rolls
     * back exactly what was already really taken, so a refused payment leaves no partial charge.
     *
     * @param entity wearer
     * @param origin origin slot of this payment
     * @param cost   amount in Joules
     *
     * @return {@code true} if the whole amount was really extracted from unreserved energy
     */
    boolean pay(LivingEntity entity, EquipmentSlot origin, long cost) {
        if (cost <= 0L) {
            return true;
        }
        if (available(origin) < cost) {
            return false;
        }
        long remaining = cost;
        List<EquipmentSlot> taken = new ArrayList<>(4);
        long[] amounts = new long[4];
        int index = 0;
        for (EquipmentSlot slot : chain(origin)) {
            long free = Math.max(0L, balances.getOrDefault(slot, 0L) - reserved.getOrDefault(slot, 0L));
            long take = Math.min(free, remaining);
            if (take <= 0L) {
                continue;
            }
            if (!OmegaEnergy.pay(entity, slot, take, false)) {
                refund(entity, taken, amounts, index);
                return false;
            }
            taken.add(slot);
            amounts[index++] = take;
            balances.put(slot, balances.getOrDefault(slot, 0L) - take);
            remaining -= take;
            if (remaining <= 0L) {
                return true;
            }
        }
        refund(entity, taken, amounts, index);
        return false;
    }

    private void refund(LivingEntity entity, List<EquipmentSlot> slots, long[] amounts, int count) {
        for (int i = 0; i < count; i++) {
            EquipmentSlot slot = slots.get(i);
            OmegaEnergy.refund(entity, slot, false, amounts[i]);
            balances.put(slot, balances.getOrDefault(slot, 0L) + amounts[i]);
        }
    }

    double affordablePoints(EquipmentSlot slot, double wanted, long price) {
        return wanted > 0.0D && price > 0L ? Math.min(wanted, (double) available(slot) / (double) price) : 0.0D;
    }
}
