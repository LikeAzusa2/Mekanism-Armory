package dev.likeazusa2.mekanismarmory.common.omega;

import java.util.ArrayList;
import java.util.List;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.common.util.StorageUtils;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * Real native energy access of the Omega armor.
 *
 * <p>The Omega pieces are native {@code ItemMekaSuitArmor} items, so each worn piece carries the genuine Mekanism strict energy
 * capability container created by the native attachment lifecycle. This class never invents a battery: it reads and extracts
 * through {@link StorageUtils#getEnergyContainer(ItemStack, int)} on the actual current stacks only.
 *
 * <h2>Origin slot</h2>
 * A payment is always bound to an origin armor slot and that slot has to hold a real worn {@link OmegaArmorItem} whose armor type
 * belongs to the slot. A backpack, a tool, a gun or any other arbitrary energy item in an armor slot is never charged for an
 * Omega ability or defense; such a payment reports {@code false} and extracts nothing.
 *
 * <h2>Sharing</h2>
 * A defense payment is shared across the whole set only when the exact four worn Omega armor types are worn
 * ({@link OmegaArmorItem#fullSet(LivingEntity)}). The share order is the origin slot first and then the fixed order
 * {@link #ORDER} {@code CHEST, LEGS, HEAD, FEET}, with the origin slot skipped so no container is counted or charged twice. A
 * payment without a full set is limited to the single origin slot.
 *
 * <h2>All-or-nothing, with an honest short extraction</h2>
 * {@link #pay} first sums what the real containers can deliver and only proceeds when the whole cost is covered. It then extracts
 * in the same order; if a container returns less than planned (an anomaly the container state did not advertise), the amount that
 * was <em>really</em> extracted is written back to the same current real containers instead of being kept while the method
 * reports a failure. A refused payment therefore never leaves a partial charge behind.
 */
public final class OmegaEnergy {

    /** Fixed share order of a shared defense payment: chest, legs, head, feet. */
    public static final List<EquipmentSlot> ORDER = List.of(EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.HEAD,
          EquipmentSlot.FEET);

    /**
     * {@return the native energy container of this stack, or {@code null} if it has none}.
     *
     * @param stack armor stack
     */
    @Nullable
    public static IEnergyContainer energy(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        return StorageUtils.getEnergyContainer(stack, 0);
    }

    /**
     * {@return the energy the given slot (or, for a defense payment on a full set, the whole share chain) can really pay}.
     *
     * <p>This is a live sum of the actual current native containers; it never overstates what {@link #pay} could extract.
     *
     * @param entity  wearer
     * @param slot    origin armor slot
     * @param defense whether this is a shared defense payment (shares only on a full set)
     */
    public static long available(LivingEntity entity, EquipmentSlot slot, boolean defense) {
        long total = 0L;
        for (ItemStack stack : shareChain(entity, slot, defense)) {
            IEnergyContainer container = energy(stack);
            if (container != null) {
                long stored = container.getEnergy();
                if (stored > 0L) {
                    total = total > Long.MAX_VALUE - stored ? Long.MAX_VALUE : total + stored;
                }
            }
        }
        return total;
    }

    /**
     * {@return whether the origin slot holds a real worn Omega armor piece of that exact slot}.
     *
     * @param entity wearer
     * @param slot   origin armor slot
     */
    public static boolean validOrigin(LivingEntity entity, EquipmentSlot slot) {
        if (entity == null || slot == null || slot.getType() != EquipmentSlot.Type.HUMANOID_ARMOR) {
            return false;
        }
        ItemStack stack = entity.getItemBySlot(slot);
        return stack.getItem() instanceof OmegaArmorItem armor && armor.getType().getSlot() == slot;
    }

    /**
     * Pays exactly {@code cost} Joules across the real current native containers, or nothing at all.
     *
     * @param entity  wearer
     * @param slot    origin armor slot, which must hold the matching Omega piece
     * @param cost    amount to extract in Joules
     * @param defense whether this is a shared defense payment (shares only on a full set)
     *
     * @return {@code true} if exactly {@code cost} was really extracted, {@code false} if nothing was left behind
     */
    public static boolean pay(LivingEntity entity, EquipmentSlot slot, long cost, boolean defense) {
        if (cost < 0L) {
            return false;
        }
        if (cost == 0L) {
            //A free payment needs no container and changes nothing
            return true;
        }
        if (!validOrigin(entity, slot)) {
            return false;
        }
        List<IEnergyContainer> containers = new ArrayList<>(4);
        long total = 0L;
        for (ItemStack stack : shareChain(entity, slot, defense)) {
            IEnergyContainer container = energy(stack);
            if (container == null) {
                continue;
            }
            long stored = container.getEnergy();
            if (stored > 0L) {
                containers.add(container);
                total = total > Long.MAX_VALUE - stored ? Long.MAX_VALUE : total + stored;
            }
        }
        if (total < cost) {
            //The real containers cannot deliver the full cost: extract nothing
            return false;
        }
        //Simulate the whole plan against the live containers before touching any of them
        long remaining = cost;
        for (IEnergyContainer container : containers) {
            if (remaining <= 0L) {
                break;
            }
            long want = Math.min(remaining, container.getEnergy());
            if (want <= 0L) {
                continue;
            }
            if (container.extract(want, Action.SIMULATE, AutomationType.MANUAL) != want) {
                return false;
            }
            remaining -= want;
        }
        if (remaining > 0L) {
            return false;
        }
        //Execute the same plan; a container that changed under us aborts the whole payment and gets its part back
        remaining = cost;
        long withdrawn = 0L;
        for (IEnergyContainer container : containers) {
            if (remaining <= 0L) {
                break;
            }
            long want = Math.min(remaining, container.getEnergy());
            if (want <= 0L) {
                continue;
            }
            long extracted = container.extract(want, Action.EXECUTE, AutomationType.MANUAL);
            if (extracted < 0L) {
                //A nonsensical negative extraction is treated as nothing taken and aborts the payment
                refund(containers, withdrawn);
                return false;
            }
            withdrawn += extracted;
            if (extracted != want) {
                //Unexpected short extraction: never keep a partial charge, put back exactly what was really taken
                refund(containers, withdrawn);
                return false;
            }
            remaining -= extracted;
        }
        return remaining <= 0L;
    }

    /**
     * Both safe ways back to a paid state after an unexpected refusal.
     *
     * @param entity     wearer
     * @param slot       origin armor slot of the original payment
     * @param defense    whether the original payment was shared
     * @param amount     amount to give back, in Joules
     */
    public static void refund(LivingEntity entity, EquipmentSlot slot, boolean defense, long amount) {
        if (amount <= 0L) {
            return;
        }
        List<IEnergyContainer> containers = new ArrayList<>(4);
        for (ItemStack stack : shareChain(entity, slot, defense)) {
            IEnergyContainer container = energy(stack);
            if (container != null) {
                containers.add(container);
            }
        }
        refund(containers, amount);
    }

    /**
     * Writes {@code amount} J back to the given real containers, filling the one that gave most and never above its capacity.
     *
     * <p>The refund goes to the <em>current</em> containers that paid, so an intervening recharge or spend is preserved instead
     * of being overwritten by an old balance snapshot.
     */
    private static void refund(List<IEnergyContainer> containers, long amount) {
        long remaining = amount;
        for (IEnergyContainer container : containers) {
            if (remaining <= 0L) {
                break;
            }
            long room = Math.max(0L, container.getMaxEnergy() - container.getEnergy());
            if (room <= 0L) {
                continue;
            }
            long back = Math.min(remaining, room);
            //The native insert contract returns the rejected remainder, not the accepted amount.
            long rejected = container.insert(back, Action.EXECUTE, AutomationType.MANUAL);
            remaining -= Math.max(0L, back - rejected);
        }
    }

    /**
     * {@return the ordered list of stacks a payment of this slot may draw from, without duplicates}.
     *
     * <p>A non-shared payment is the single origin slot. A shared defense payment is the origin slot followed by the fixed
     * {@link #ORDER}, and only when the exact four Omega armor types are worn; otherwise it degrades to the single origin slot.
     *
     * @param entity  wearer
     * @param slot    origin armor slot
     * @param defense whether this is a shared defense payment
     */
    private static List<ItemStack> shareChain(LivingEntity entity, EquipmentSlot slot, boolean defense) {
        List<ItemStack> chain = new ArrayList<>(4);
        if (entity == null || slot == null) {
            return chain;
        }
        ItemStack origin = entity.getItemBySlot(slot);
        if (!origin.isEmpty()) {
            chain.add(origin);
        }
        if (defense && OmegaArmorItem.fullSet(entity)) {
            for (EquipmentSlot share : ORDER) {
                if (share == slot) {
                    continue;
                }
                ItemStack stack = entity.getItemBySlot(share);
                if (!stack.isEmpty()) {
                    chain.add(stack);
                }
            }
        }
        return chain;
    }
}
