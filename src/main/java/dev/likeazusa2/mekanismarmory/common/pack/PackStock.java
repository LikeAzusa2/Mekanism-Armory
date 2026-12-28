package dev.likeazusa2.mekanismarmory.common.pack;

import com.mojang.serialization.DataResult;
import dev.likeazusa2.mekanismarmory.common.item.GunCanisterItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/** Immutable component. The server and HUD share the same derived, unsaved index. */
public final class PackStock {
    public static final PackStock EMPTY = new PackStock(List.of());
    public static final StreamCodec<RegistryFriendlyByteBuf, PackStock> STREAM_CODEC =
          ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list(54)).map(
                stacks -> checked(stacks).getOrThrow(), stock -> stock.items);
    private final List<ItemStack> items;
    private final int hash;
    private final int[] counts = new int[Ammo.TYPES.length];
    private final int[] first = new int[Ammo.TYPES.length];
    private int used;

    private PackStock(List<ItemStack> data) {
        int end = data.size();
        while (end > 0 && data.get(end - 1).isEmpty()) end--;
        items = List.copyOf(data.subList(0, end));
        hash = ItemStack.hashStackList(items);
        for (int i = 0; i < items.size(); i++) {
            var stack = items.get(i);
            if (stack.isEmpty()) continue;
            used++;
            Ammo a = Ammo.loose(stack);
            if (a != null) {
                if (counts[a.ordinal()] == 0) first[a.ordinal()] = i;
                counts[a.ordinal()] += stack.getCount();
            }
        }
    }

    public static boolean allowed(ItemStack s) {
        return !s.isEmpty() && !s.has(ArmoryGunData.PACK_STOCK) && !s.has(net.minecraft.core.component.DataComponents.CONTAINER)
              && (Ammo.loose(s) != null || Ammo.capacity(s) > 0 || s.getItem() instanceof GunCanisterItem);
    }

    public static DataResult<PackStock> decode(ItemContainerContents items) {
        return checked(items.stream().toList());
    }

    private static DataResult<PackStock> checked(List<ItemStack> items) {
        if (items.size() > 54 || items.stream().anyMatch(s -> !s.isEmpty() && (!allowed(s) || s.getCount() > s.getMaxStackSize())))
            return DataResult.error(() -> "Invalid ammunition pack contents");
        return DataResult.success(new PackStock(items));
    }

    public static PackStock of(ItemStack pack) { return pack.getOrDefault(ArmoryGunData.PACK_STOCK, EMPTY); }
    public ItemContainerContents items() { return ItemContainerContents.fromItems(items); }
    public int used() { return used; }
    public int size() { return items.size(); }
    public int count(Ammo type) { return counts[type.ordinal()]; }
    // Internal readers must never mutate a stack held by a published component.
    ItemStack peek(int slot) { return items.get(slot); }
    public ItemStack get(int slot) { return slot < size() ? items.get(slot).copy() : ItemStack.EMPTY; }

    public List<ItemStack> edit(int slots) {
        List<ItemStack> result = new ArrayList<>(slots);
        for (int i = 0; i < slots; i++) result.add(get(i));
        return result;
    }

    public static void save(ItemStack pack, List<ItemStack> data) {
        if (!(pack.getItem() instanceof AmmoPack item) || data.size() > item.slots) throw new IllegalArgumentException();
        var stock = checked(data.stream().map(ItemStack::copy).toList()).getOrThrow();
        publish(pack, stock);
    }

    private static void publish(ItemStack pack, PackStock stock) {
        if (stock.used == 0) pack.remove(ArmoryGunData.PACK_STOCK);
        else pack.set(ArmoryGunData.PACK_STOCK, stock);
    }

    void spend(ItemStack pack, Ammo type, int dest, ItemStack filled) {
        // Copy only changed stacks on the firing path. Other slots are immutable snapshots.
        List<ItemStack> data = new ArrayList<>(items);
        int slot = first[type.ordinal()];
        ItemStack round = items.get(slot);
        data.set(slot, round.getCount() == 1 ? ItemStack.EMPTY : round.copyWithCount(round.getCount() - 1));
        if (dest >= 0) data.set(dest, filled);
        publish(pack, new PackStock(data));
    }

    static int room(ItemStack pack, ItemStack add) {
        var contents = of(pack);
        int room = (((AmmoPack)pack.getItem()).slots - contents.used) * add.getMaxStackSize();
        if (add.isStackable()) for (int i = 0; i < contents.size(); i++) {
            ItemStack s = contents.items.get(i);
            if (ItemStack.isSameItemSameComponents(s, add)) room += s.getMaxStackSize() - s.getCount();
        }
        return room;
    }

    static void insert(ItemStack pack, ItemStack add) {
        if (!allowed(add)) return;
        var data = of(pack).edit(((AmmoPack) pack.getItem()).slots);
        if (add.isStackable()) for (ItemStack s : data) {
            if (!ItemStack.isSameItemSameComponents(s, add)) continue;
            int n = Math.min(add.getCount(), s.getMaxStackSize() - s.getCount());
            s.grow(n);
            add.shrink(n);
            if (add.isEmpty()) break;
        }
        for (int i = 0; !add.isEmpty() && i < data.size(); i++)
            if (data.get(i).isEmpty()) data.set(i, add.split(add.getMaxStackSize()));
        save(pack, data);
    }

    @Override public boolean equals(Object obj) { return this == obj || obj instanceof PackStock s && hash == s.hash && ItemStack.listMatches(items, s.items); }
    @Override public int hashCode() { return hash; }
}
