package dev.likeazusa2.mekanismarmory.common.combat;

import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.common.util.StorageUtils;
import net.minecraft.world.item.ItemStack;

/**
 * Energy budget of the Atomic Edge for the Armory combat units.
 *
 * <p>Three different claims can exist on the energy of one weapon while a primary hit is being processed, in this order:
 * <ol>
 * <li>the native attack amplification unit, which extracts its own cost much later in {@code AtomicEdgeItem#hurtEnemy},</li>
 * <li>a unit that reserves its cost before the legacy units decide (the Temporal Overdrive Unit),</li>
 * <li>the legacy Atomic Disintegration and Shield Breaker units, which settle inside the damage sequence itself.</li>
 * </ol>
 * {@link #available(ItemStack)} is the amount a later unit may spend: the stored energy minus the amplification reservation
 * minus the {@link #preLegacyReserve(ItemStack) pre-legacy reservation} of the running attack. {@link #tryPay(ItemStack, long)}
 * is a single all-or-nothing payment that never leaves a partial charge behind.
 *
 * <p>A reservation is never an extraction: it only lowers the budget of the other units of the same attack, and it lives
 * exactly as long as the recorded attack of the current thread. Damage that is caused re-entrantly by another unit while an
 * attack is running shares the outer reservation, and an independent moment without a recorded attack (a standalone ability,
 * a per-tick field) has no reservation at all, so it can naturally only spend what the amplification unit does not need
 * either. {@link #availableBeforeReservation(ItemStack)} is the separate, deliberately conservative quote a unit uses while it
 * decides whether it may reserve, because the amplification cost of a melee hit is only known to be needed once that hit
 * really runs.
 */
public final class AdvancedEnergy {

    private AdvancedEnergy() {
    }

    /**
     * {@return the energy a unit of this weapon may spend on the running attack without starving the attack amplification unit
     * or an already reserved unit}.
     *
     * <p>This is {@code stored - amplificationReserve - preLegacyReserve}, clamped to zero, using the real reservation of the
     * running attack only. The amplification reservation is non-zero only while the recorded main attack of this weapon is
     * really running, so an independent moment (a standalone ability, a per-tick field, a payment between two attacks) has no
     * amplification reservation and can spend the full stored energy; the native amplification unit only extracts during a
     * melee {@code hurtEnemy}, so it does not need that energy for a non-melee action. A payment therefore never refuses an
     * amount that the weapon really can pay.
     *
     * @param weapon Atomic Edge stack
     */
    public static long available(ItemStack weapon) {
        IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
        if (energy == null) {
            return 0L;
        }
        long stored = energy.getEnergy();
        long reserve = amplificationReserve(weapon);
        long budget = stored <= 0L || stored <= reserve ? 0L : stored - reserve;
        long preLegacy = preLegacyReserve(weapon);
        return budget <= preLegacy ? 0L : budget - preLegacy;
    }

    /**
     * {@return the stored energy of this weapon minus the potential attack amplification cost, used as the quote of a unit
     * that is about to reserve for the next hit}.
     *
     * <p>This is the conservative budget of a unit that is itself allowed to reserve ahead of the legacy units: it deliberately
     * ignores the pre-legacy reservation, because that reservation belongs to the very hit the calling unit is pricing. The
     * potential amplification cost is subtracted even outside a recorded attack, so a live attribute query (the Temporal
     * Overdrive attack speed) and the arming of the next hit still keep enough energy for the amplification unit and never add
     * a unit that only the unit cost but not the amplification cost could afford. It is a quote only: it must not be used as
     * the budget of an actual payment, which uses {@link #available(ItemStack)}.
     *
     * @param weapon Atomic Edge stack
     */
    public static long availableBeforeReservation(ItemStack weapon) {
        IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
        if (energy == null) {
            return 0L;
        }
        long stored = energy.getEnergy();
        long reserve = AtomicDisintegrationCombat.reservedForAttackAmplification(weapon);
        return stored <= 0L || stored <= reserve ? 0L : stored - reserve;
    }

    /**
     * {@return the energy that must stay available for the native attack amplification unit's own late extraction}.
     *
     * <p>The attack amplification unit extracts its cost in {@code AtomicEdgeItem#hurtEnemy}, after the damage sequence, so
     * every Armory unit that spends during the damage sequence has to leave this amount untouched. This is only non-zero while
     * the recorded main attack of this weapon is really running on this thread; an independent moment (a standalone ability,
     * a per-tick field, an attribute query outside an attack) has no reservation and returns {@code 0}.
     *
     * @param weapon Atomic Edge stack
     */
    public static long amplificationReserve(ItemStack weapon) {
        return AdvancedCombatEvents.amplificationReserveFor(weapon);
    }

    /**
     * {@return the cost a unit reserved on this weapon for the running attack and has not paid yet, or {@code 0}}.
     *
     * <p>The legacy Atomic Disintegration and Shield Breaker units have to subtract this amount from the energy they see, so
     * a reservation taken by the higher priority Temporal Overdrive Unit can never be spent a second time by them. Outside a
     * recorded attack, or after the attack paid or dropped its reservation, this is {@code 0}.
     *
     * @param weapon Atomic Edge stack
     */
    public static long preLegacyReserve(ItemStack weapon) {
        return AdvancedCombatEvents.reservedCost(weapon);
    }

    /**
     * Pays the exact amount in one step, or nothing at all.
     *
     * <p>The full amount is first checked against {@link #available(ItemStack)} - the stored energy minus the amplification
     * reservation and the pre-legacy reservation of the running attack - so a payment can never steal energy that the native
     * attack amplification unit or a higher priority unit of the same attack still needs. Only then is the full amount
     * verified with a simulation before the real extraction, so a container that cannot deliver the complete cost is never
     * charged partially. Negative costs, non-positive results and overflowed values are rejected before the container is
     * touched.
     *
     * @param weapon Atomic Edge stack
     * @param cost   amount to extract in Joules
     *
     * @return {@code true} if exactly this amount was extracted, {@code false} if nothing was extracted
     */
    public static boolean tryPay(ItemStack weapon, long cost) {
        if (cost < 0L) {
            return false;
        }
        if (cost == 0L) {
            return true;
        }
        //A cost that does not fit into the budget of this attack (amplification and pre-legacy reservations included) is
        //rejected as a whole, so it can never eat into energy another unit of the same attack still needs
        if (cost > available(weapon)) {
            return false;
        }
        IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
        if (energy == null) {
            return false;
        }
        long stored = energy.getEnergy();
        if (stored < 0L || cost > stored) {
            //A negative stored value or a cost larger than the container can never be paid in full
            return false;
        }
        if (energy.extract(cost, Action.SIMULATE, AutomationType.MANUAL) != cost) {
            return false;
        }
        return energy.extract(cost, Action.EXECUTE, AutomationType.MANUAL) == cost;
    }

    /**
     * {@return the raw stored energy of this weapon, or {@code 0} if it has no energy container}.
     *
     * @param weapon Atomic Edge stack
     */
    public static long stored(ItemStack weapon) {
        IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
        return energy == null ? 0L : energy.getEnergy();
    }
}
