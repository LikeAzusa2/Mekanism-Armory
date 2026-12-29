package dev.likeazusa2.mekanismarmory.common.weapon;

import dev.likeazusa2.mekanismarmory.common.pack.PackStock;
import dev.likeazusa2.mekanismarmory.common.pack.PackSupply;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** A quote never moves items. All snapshots and outputs are checked/prepared before the first commit write. */
public final class MagazineReloadPlan {
    // Internal quote slots follow the vanilla offhand slot. Never accepted as client-selected slots.
    private static final int PACK_START = Inventory.SLOT_OFFHAND + 1;

    public interface Magazine {
        boolean accepts(ItemStack stack);
        boolean typeMatches(ItemStack stack);
        int rounds(ItemStack stack);
        int capacity(ItemStack stack);
        void fill(ItemStack stack, int rounds);
    }

    private record Input(int slot, ItemStack reference, ItemStack snapshot, int debit, PackStock stock) {
        static Input freeze(Inventory inventory, int slot, ItemStack value, int debit) {
            if (slot < PACK_START) return new Input(slot, value, value.copy(), debit, null);
            ItemStack pack = PackSupply.active(inventory);
            return new Input(slot - PACK_START, pack, value.copy(), debit, PackStock.of(pack));
        }

        void write(Inventory inventory, ItemStack value) {
            if (stock == null) inventory.setItem(slot, value);
            else {
                var data = PackStock.of(reference).edit(stock.size());
                data.set(slot, value);
                PackStock.save(reference, data);
            }
        }

        boolean valid(Inventory inventory) {
            if (stock != null) return reference == PackSupply.active(inventory) && stock == PackStock.of(reference);
            ItemStack live = inventory.getItem(slot);
            return live == reference && ItemStack.matches(live, snapshot);
        }
    }

    private final ItemStack gunReference;
    private final int gunCount;
    private final ItemStack oldMagazine;
    private final ItemStack result;
    private final Input spare;
    private final List<Input> rounds;
    private final LoadingKind kind;
    private final int plannedRounds;
    private final int duration;

    private MagazineReloadPlan(ItemStack gun, ItemStack oldMagazine, ItemStack result, @Nullable Input spare,
          List<Input> rounds, LoadingKind kind, int plannedRounds, int duration) {
        gunReference = gun;
        gunCount = gun.getCount();
        this.oldMagazine = oldMagazine.copy();
        this.result = result.copy();
        this.spare = spare;
        this.rounds = List.copyOf(rounds);
        this.kind = kind;
        this.plannedRounds = plannedRounds;
        this.duration = duration;
    }

    @Nullable
    public static MagazineReloadPlan quote(Inventory inventory, ItemStack gun, ItemStack loaded, Magazine magazine,
          Predicate<ItemStack> looseRound, int baseTicks, int perRoundTicks, int swapTicks) {
        return quote(inventory, gun, loaded, magazine, looseRound, baseTicks, perRoundTicks, swapTicks, 0);
    }

    /** A zero required capacity retains automatic candidate selection for an ordinary short R press. */
    @Nullable
    public static MagazineReloadPlan quote(Inventory inventory, ItemStack gun, ItemStack loaded, Magazine magazine,
          Predicate<ItemStack> looseRound, int baseTicks, int perRoundTicks, int swapTicks, int requiredCapacity) {
        if (requiredCapacity < 0) throw new IllegalArgumentException("Negative required magazine capacity");
        boolean compatible = magazine.accepts(loaded);
        int current = compatible ? magazine.rounds(loaded) : 0;
        int loadedCapacity = compatible ? magazine.capacity(loaded) : 0;
        boolean loadedMatches = requiredCapacity == 0 || loadedCapacity == requiredCapacity;
        if (compatible && loadedMatches && magazine.typeMatches(loaded) && current == loadedCapacity) return null;
        if (current == 0 && PackSupply.preferSpare(inventory)) {
            int bestSlot = -1, bestCount = 0;
            for (int slot : slots(inventory)) {
                ItemStack stack = read(inventory, slot);
                if (!magazine.accepts(stack) || !magazine.typeMatches(stack)
                      || requiredCapacity != 0 && requiredCapacity != magazine.capacity(stack)) continue;
                int count = magazine.rounds(stack);
                if (count == magazine.capacity(stack) && count > bestCount) {
                    bestSlot = slot;
                    bestCount = count;
                }
            }
            if (bestSlot >= 0) {
                ItemStack stack = read(inventory, bestSlot);
                return new MagazineReloadPlan(gun, loaded, stack, Input.freeze(inventory, bestSlot, stack, 0),
                      List.of(), LoadingKind.SWAP, bestCount, swapTicks);
            }
        }
        // A nonempty magazine can only receive its own ammo. An empty universal magazine may adopt the requested identity.
        if (compatible && loadedMatches && (current == 0 || magazine.typeMatches(loaded))) {
            List<Input> inputs = inputs(inventory, looseRound, loadedCapacity - current);
            int count = inputs.stream().mapToInt(Input::debit).sum();
            if (count > 0) {
                ItemStack filled = loaded.copy();
                magazine.fill(filled, current + count);
                return new MagazineReloadPlan(gun, loaded, filled, null, inputs, LoadingKind.LOOSE, count,
                      baseTicks + perRoundTicks * count);
            }
        }
        Input best = null;
        Input empty = null;
        int most = 0;
        for (int slot : slots(inventory)) {
            ItemStack stack = read(inventory, slot);
            if (!magazine.accepts(stack)) continue;
            if (requiredCapacity != 0 && magazine.capacity(stack) != requiredCapacity) continue;
            int amount = magazine.rounds(stack);
            if (amount == 0 && empty == null) empty = Input.freeze(inventory, slot, stack, 0);
            if (magazine.typeMatches(stack) && amount > most) {
                most = amount;
                best = Input.freeze(inventory, slot, stack, 0);
            }
        }
        if (best != null) return new MagazineReloadPlan(gun, loaded, best.snapshot, best, List.of(),
              LoadingKind.SWAP, most, swapTicks);
        if (empty != null) {
            List<Input> inputs = inputs(inventory, looseRound, magazine.capacity(empty.snapshot));
            int count = inputs.stream().mapToInt(Input::debit).sum();
            if (count > 0) {
                ItemStack filled = empty.snapshot.copy();
                magazine.fill(filled, count);
                return new MagazineReloadPlan(gun, loaded, filled, empty, inputs, LoadingKind.FILL_SWAP, count,
                      baseTicks + perRoundTicks * count + swapTicks);
            }
        }
        return null;
    }

    /** Explicit selection may replace even a fuller magazine. Never accept an armor or crafting slot. */
    @Nullable
    public static MagazineReloadPlan quoteSpare(Inventory inventory, ItemStack gun, ItemStack loaded,
          Magazine magazine, int slot, int ticks) {
        if ((slot < 0 || slot >= 36) && slot != Inventory.SLOT_OFFHAND) return null;
        ItemStack stack = read(inventory, slot);
        if (!magazine.accepts(stack) || !magazine.typeMatches(stack) || magazine.rounds(stack) == 0) return null;
        Input spare = Input.freeze(inventory, slot, stack, 0);
        return new MagazineReloadPlan(gun, loaded, stack, spare, List.of(), LoadingKind.SWAP, magazine.rounds(stack), ticks);
    }

    public boolean valid(Inventory inventory, ItemStack gun, ItemStack loaded) {
        // The owning session validates hand/slot/mode. Energy and cosmetic components may change independently.
        return gun == gunReference && gun.getCount() == gunCount && ItemStack.matches(loaded, oldMagazine)
              && (spare == null || spare.valid(inventory)) && rounds.stream().allMatch(input -> input.valid(inventory));
    }

    /** Invoke only after valid(), on the server thread; writes have no capability callbacks or resource extraction. */
    public void commit(Inventory inventory, java.util.function.Consumer<ItemStack> setLoaded) {
        List<ItemStack> residual = rounds.stream().map(input -> input.snapshot.copyWithCount(input.snapshot.getCount() - input.debit)).toList();
        ItemStack output = result.copy();
        ItemStack returned = oldMagazine.copy();
        setLoaded.accept(output);
        for (int i = 0; i < rounds.size(); i++) rounds.get(i).write(inventory, residual.get(i));
        if (spare != null) spare.write(inventory, returned);
        inventory.setChanged();
        if (plannedRounds > 0 && inventory.player instanceof net.minecraft.server.level.ServerPlayer player) {
            dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(player, "ch2_ammo_craft");
        }
    }

    /** Only for automatic reloads of the same ammunition. A different shell can change capacity. */
    public boolean isRedundantSwap(int loadedRounds) {
        return kind == LoadingKind.SWAP && oldMagazine.is(result.getItem()) && plannedRounds <= loadedRounds;
    }

    public LoadingKind kind() { return kind; }
    public int plannedRounds() { return plannedRounds; }
    public int duration() { return duration; }

    private static List<Input> inputs(Inventory inventory, Predicate<ItemStack> round, int needed) {
        List<Input> result = new ArrayList<>();
        for (int slot : slots(inventory)) {
            if (needed <= 0) break;
            ItemStack stack = read(inventory, slot);
            if (stack.isEmpty() || !round.test(stack)) continue;
            int debit = Math.min(needed, stack.getCount());
            result.add(Input.freeze(inventory, slot, stack, debit));
            needed -= debit;
        }
        return result;
    }

    public ItemStack replacement() { return result.copy(); }

    public static MagazineReloadPlan packedSwap(Inventory inv, ItemStack gun, ItemStack loaded, int index, int ticks) {
        ItemStack value = read(inv, index + PACK_START);
        return new MagazineReloadPlan(gun, loaded, value, Input.freeze(inv, index + PACK_START, value, 0),
              List.of(), LoadingKind.SWAP, 0, ticks);
    }

    private static ItemStack read(Inventory inv, int slot) {
        return slot < PACK_START ? inv.getItem(slot) : PackStock.of(PackSupply.active(inv)).get(slot - PACK_START);
    }

    private static int[] slots(Inventory inventory) {
        int[] slots = new int[37 + PackStock.of(PackSupply.active(inventory)).size()];
        for (int i = 37; i < slots.length; i++) slots[i] = PACK_START + (i - 37);
        for (int i = 0; i < 36; i++) slots[i] = i;
        slots[36] = Inventory.SLOT_OFFHAND;
        return slots;
    }
}
