package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import java.util.ArrayList;
import java.util.EnumMap;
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
    // The origin always pays first. Build the four possible orders once, outside the hit path.
    private static final EnumMap<EquipmentSlot, List<EquipmentSlot>> SHARED = new EnumMap<>(EquipmentSlot.class);
    private static final EnumMap<EquipmentSlot, List<EquipmentSlot>> SINGLE = new EnumMap<>(EquipmentSlot.class);
    private static final int SLOT_COUNT = EquipmentSlot.values().length;
    static {
        for (EquipmentSlot origin : OmegaEnergy.ORDER) {
            List<EquipmentSlot> slots = new ArrayList<>(OmegaEnergy.ORDER);
            slots.remove(origin);
            slots.addFirst(origin);
            SHARED.put(origin, List.copyOf(slots));
            SINGLE.put(origin, List.of(origin));
        }
    }

    private final long[] balances = new long[SLOT_COUNT];
    private final long[] reserved = new long[SLOT_COUNT];
    private final boolean shared;

    private DefensePlan(LivingEntity entity) {
        shared = entity != null && OmegaArmorItem.fullSet(entity);
        for (EquipmentSlot slot : OmegaArmorItem.ARMOR_SLOTS) {
            balances[slot.ordinal()] = OmegaEnergy.available(entity, slot, false);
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
            balances[slot.ordinal()] = Math.min(balances[slot.ordinal()], OmegaEnergy.available(entity, slot, false));
        }
    }

    private List<EquipmentSlot> chain(EquipmentSlot origin) {
        return (shared ? SHARED : SINGLE).get(origin);
    }

    private long free(EquipmentSlot slot) {
        return Math.max(0L, balances[slot.ordinal()] - reserved[slot.ordinal()]);
    }

    private long available(EquipmentSlot origin) {
        long total = 0L;
        for (EquipmentSlot slot : chain(origin)) {
            long value = free(slot);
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
            long free = free(slot);
            long take = Math.min(free, remaining);
            if (take > 0L) {
                reserved[slot.ordinal()] += take;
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
            long used = Math.min(free(slot), remaining);
            balances[slot.ordinal()] -= used;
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
        if (free(origin) >= cost) {
            if (!OmegaEnergy.pay(entity, origin, cost, false)) return false;
            balances[origin.ordinal()] -= cost;
            return true;
        }
        if (!shared || available(origin) < cost) return false;
        long remaining = cost;
        long[] taken = new long[SLOT_COUNT];
        for (EquipmentSlot slot : chain(origin)) {
            long take = Math.min(free(slot), remaining);
            if (take <= 0L) continue;
            if (!OmegaEnergy.pay(entity, slot, take, false)) break;
            taken[slot.ordinal()] = take;
            balances[slot.ordinal()] -= take;
            remaining -= take;
            if (remaining == 0L) return true;
        }
        for (EquipmentSlot slot : chain(origin)) {
            long amount = taken[slot.ordinal()];
            if (amount > 0L) {
                OmegaEnergy.refund(entity, slot, false, amount);
                balances[slot.ordinal()] += amount;
            }
        }
        return false;
    }

    Absorption quote(EquipmentSlot slot, double wanted, long price) {
        return Absorption.quote(wanted, price, available(slot));
    }

    record Absorption(double points, long cost) {
        private static final Absorption NONE = new Absorption(0, 0);

        static Absorption quote(double wanted, long price, long available) {
            if (!(wanted > 0D) || price <= 0L || available <= 0L) return NONE;
            // Cap in whole Joules before converting back to points. Repricing the affordable
            // fraction with ceil((budget / price) * price) can incorrectly require budget + 1.
            long cost = Math.min(available, (long) Math.ceil(wanted * price));
            return new Absorption(Math.min(wanted, (double) cost / price), cost);
        }
    }
}
