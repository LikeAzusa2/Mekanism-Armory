package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.common.util.StorageUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/**
 * Resonant Feed: moves real energy from the wearer's Omega chest piece into an energized item held in the hand.
 *
 * <h2>Conservation</h2>
 * Only energy that the destination's native capability actually accepts is ever debited from the source. The transfer is
 * performed as a simulate-then-execute pair on both containers: the amount the destination can accept is computed first, the
 * source is asked to extract exactly that amount, and only the amount really extracted is inserted. Any part of the
 * extraction that the destination then refuses is returned to the <em>current</em> source container, so no energy is
 * conjured or lost. The native extraction and insertion rate limits are respected because every operation goes through the
 * native container methods rather than a raw balance write.
 *
 * <h2>Rate and reserve</h2>
 * The configured {@code transfer_rate} is the total budget of one tick, shared across the main hand and the off hand, so two
 * fed items never move more than the configured rate together. The source chest always keeps at least the configured
 * {@code reserve_energy} Joules; the feed never drains below it. A hand that holds the same stack as the source is skipped
 * (no same-stack transfer), and the off hand is only fed when {@code feed_offhand} is enabled.
 */
public final class ResonantFeedAbility {

    private ResonantFeedAbility() {
    }

    /**
     * {@return the configured transfer rate in Joules per tick, or {@code 0} when the chest unit is missing or disabled}
     *
     * @param player feeding player
     */
    public static long transferRate(ServerPlayer player) {
        return Math.round(ArmoryOmegaModules.number(player, Kind.RESONANT_FEED, "transfer_rate"));
    }

    /**
     * {@return the configured source reserve in Joules, or {@code 0} when the chest unit is missing or disabled}
     *
     * @param player feeding player
     */
    public static long reserve(ServerPlayer player) {
        return Math.round(ArmoryOmegaModules.number(player, Kind.RESONANT_FEED, "reserve_energy"));
    }

    /**
     * Runs one tick of the feed and returns the total energy actually moved into the hands this tick.
     *
     * <p>This is the public testable entry point. It is a no-op that returns {@code 0} when the unit is missing or disabled,
     * the rate is zero, the source has no energy above the reserve, or no hand holds a feedable energized item.
     *
     * @param player feeding player
     *
     * @return the total energy really transferred this tick, in Joules
     */
    public static long feed(ServerPlayer player) {
        if (player == null) {
            return 0L;
        }
        long rate = transferRate(player);
        if (rate <= 0L) {
            return 0L;
        }
        long reserve = reserve(player);
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (!OmegaArmorItem.isOmega(chest)) {
            return 0L;
        }
        IEnergyContainer source = StorageUtils.getEnergyContainer(chest, 0);
        if (source == null) {
            return 0L;
        }
        long budget = rate;
        long moved = 0L;
        boolean mainHand = ArmoryOmegaModules.flag(player, Kind.RESONANT_FEED, "feed_mainhand");
        boolean offHand = ArmoryOmegaModules.flag(player, Kind.RESONANT_FEED, "feed_offhand");
        if (mainHand) {
            long transferred = feedHand(player, source, chest, player.getMainHandItem(), budget, reserve);
            moved += transferred;
            budget -= transferred;
        }
        if (offHand && budget > 0L) {
            long transferred = feedHand(player, source, chest, player.getOffhandItem(), budget, reserve);
            moved += transferred;
        }
        return moved;
    }

    /**
     * Feeds one hand up to {@code budget} Joules, never draining the source below {@code reserve}.
     */
    private static long feedHand(ServerPlayer player, IEnergyContainer source, ItemStack chest, ItemStack held,
          long budget, long reserve) {
        if (held.isEmpty() || held == chest) {
            //No same-stack transfer: a hand holding the source chest itself is skipped.
            return 0L;
        }
        IEnergyContainer destination = StorageUtils.getEnergyContainer(held, 0);
        if (destination == null || destination == source) {
            return 0L;
        }
        long available = source.getEnergy() - reserve;
        if (available <= 0L) {
            return 0L;
        }
        long offered = Math.min(budget, available);
        if (offered <= 0L) {
            return 0L;
        }
        //How much the destination can really accept (native insertion rate limit respected).
        long accepted = offered - destination.insert(offered, Action.SIMULATE, AutomationType.MANUAL);
        if (accepted <= 0L) {
            return 0L;
        }
        //Extract exactly what the destination can accept; the native extraction rate limit is respected here.
        long extracted = source.extract(accepted, Action.EXECUTE, AutomationType.MANUAL);
        if (extracted <= 0L) {
            return 0L;
        }
        long inserted = extracted - destination.insert(extracted, Action.EXECUTE, AutomationType.MANUAL);
        if (inserted < extracted) {
            //Return the amount the destination refused to the CURRENT source container, so nothing is lost.
            long unapplied = extracted - inserted;
            IEnergyContainer current = StorageUtils.getEnergyContainer(chest, 0);
            if (current != null) {
                grant(current, unapplied);
            }
        }
        return inserted;
    }

    private static void grant(IEnergyContainer container, long amount) {
        if (amount <= 0L) {
            return;
        }
        long stored = container.getEnergy();
        long room = Math.max(0L, container.getMaxEnergy() - stored);
        container.setEnergy(stored + Math.min(amount, room));
    }
}
