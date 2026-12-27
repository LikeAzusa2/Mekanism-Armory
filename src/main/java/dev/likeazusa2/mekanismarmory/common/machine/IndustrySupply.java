package dev.likeazusa2.mekanismarmory.common.machine;

import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import dev.likeazusa2.mekanismarmory.common.recipe.IndustryMaterials;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.common.inventory.container.slot.HotBarSlot;
import mekanism.common.inventory.container.slot.MainInventorySlot;
import mekanism.common.inventory.slot.InputInventorySlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeInput;

/** Top up complete operations only. Output, upgrade, offhand and energy slots never participate. */
public final class IndustrySupply implements RecipeInput {
    private static final int MAX_BATCHES = 64;

    public enum Result {
        READY, MISSING, NO_ROOM, FULL, BUSY, CHANGED;

        public String key() {
            return "gui.mekanismarmory.industry.supply." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    private final List<InputInventorySlot> machine;
    private final List<Slot> sources = new ArrayList<>();
    private final ArmoryIndustryRecipe recipe;

    IndustrySupply(ArmoryIndustryMenu menu, Player player, ArmoryIndustryRecipe recipe) {
        this.recipe = recipe;
        machine = menu.getTileEntity().inputSlots();
        for (Slot slot : menu.slots) {
            if ((slot instanceof MainInventorySlot || slot instanceof HotBarSlot) && slot.container == player.getInventory()
                  && slot.hasItem() && slot.mayPickup(player) && slot.getItem().getComponentsPatch().isEmpty() && inputOrder(slot.getItem()) >= 0) {
                sources.add(slot);
            }
        }
        // Match the order shown on the machine. Within each ingredient merge first, then take larger stacks.
        sources.sort(Comparator.comparingInt((Slot slot) -> inputOrder(slot.getItem()))
              .thenComparing(slot -> !merges(slot.getItem())).thenComparingInt(slot -> -slot.getItem().getCount()));
    }

    private int inputOrder(ItemStack stack) {
        for (int i = 0; i < recipe.inputs().size(); i++) {
            if (recipe.inputs().get(i).ingredient().test(stack)) return i;
        }
        return -1;
    }

    private boolean merges(ItemStack stack) {
        for (var input : machine) {
            if (ItemStack.isSameItemSameComponents(stack, input.getStack()) && input.getCount() < input.getLimit(stack)) return true;
        }
        return false;
    }

    @Override public int size() {
        return machine.size() + sources.size();
    }

    @Override public ItemStack getItem(int slot) {
        return slot < machine.size() ? machine.get(slot).getStack() : sources.get(slot - machine.size()).getItem();
    }

    /** Try the next batch, or the largest complete group that fits. No external writes during planning. */
    Result supply(boolean bulk, boolean execute) {
        var items = new IndustryMaterials(recipe.inputs(), this, 1);
        // Most requests start with an incomplete batch. Only search for already stocked batches if one fits.
        int low = items.match(machine.size()).complete() ? 1 : 0;
        int high = low == 0 ? 0 : MAX_BATCHES;
        while (low < high) {
            int mid = (low + high + 1) / 2;
            if (items.reset(mid).match(machine.size()).complete()) low = mid;
            else high = mid - 1;
        }
        if (low == MAX_BATCHES) return Result.FULL;
        Plan best = plan(items, low + 1);
        if (best.result != Result.READY) return best.result;
        if (bulk) {
            low++;
            high = MAX_BATCHES;
            while (low < high) {
                int mid = (low + high + 1) / 2;
                Plan attempt = plan(items, mid);
                if (attempt.result == Result.READY) {
                    best = attempt;
                    low = mid;
                } else {
                    high = mid - 1;
                }
            }
        }
        if (execute) commit(best);
        return Result.READY;
    }

    private record Plan(Result result, int[] removed, List<ItemStack> additions) {
        Plan(Result result) {
            this(result, null, List.of());
        }
    }

    private Plan plan(IndustryMaterials items, int batches) {
        items.reset(batches).match(machine.size()).match(size());
        if (!items.complete()) return new Plan(Result.MISSING);
        List<ItemStack> additions = new ArrayList<>(machine.size());
        for (int i = 0; i < machine.size(); i++) additions.add(ItemStack.EMPTY);
        for (int i = 0; i < sources.size(); i++) {
            int needed = items.used(machine.size() + i);
            if (needed == 0) continue;
            ItemStack source = sources.get(i).getItem();
            // First merge into occupied slots, then fill unused slots. Never displace another item.
            for (int pass = 0; pass < 2 && needed > 0; pass++) {
                for (int j = 0; j < machine.size() && needed > 0; j++) {
                    InputInventorySlot destination = machine.get(j);
                    ItemStack added = additions.get(j);
                    ItemStack existing = added.isEmpty() ? destination.getStack() : added;
                    if (existing.isEmpty() != (pass == 1)) continue;
                    if (!existing.isEmpty() && !ItemStack.isSameItemSameComponents(existing, source)) continue;
                    int room = destination.getLimit(source) - destination.getCount() - added.getCount();
                    if (room <= 0) continue;
                    int moved = Math.min(needed, room);
                    additions.set(j, source.copyWithCount(added.getCount() + moved));
                    needed -= moved;
                }
            }
            if (needed > 0) return new Plan(Result.NO_ROOM);
        }
        for (int i = 0; i < machine.size(); i++) {
            ItemStack added = additions.get(i);
            if (!added.isEmpty() && !machine.get(i).insertItem(added, Action.SIMULATE, AutomationType.MANUAL).isEmpty()) {
                return new Plan(Result.NO_ROOM);
            }
        }
        int[] removed = new int[sources.size()];
        for (int i = 0; i < removed.length; i++) removed[i] = items.used(machine.size() + i);
        return new Plan(Result.READY, removed, additions);
    }

    /** Called synchronously on the server with the same menu, slots and input snapshots just simulated. */
    private void commit(Plan plan) {
        for (int i = 0; i < sources.size(); i++) {
            int count = plan.removed[i];
            if (count > 0) {
                Slot slot = sources.get(i);
                ItemStack stack = slot.getItem();
                slot.set(stack.copyWithCount(stack.getCount() - count));
            }
        }
        for (int i = 0; i < machine.size(); i++) {
            ItemStack added = plan.additions.get(i);
            if (!added.isEmpty()) {
                InputInventorySlot slot = machine.get(i);
                slot.setStack(added.copyWithCount(slot.getCount() + added.getCount()));
            }
        }
    }
}
