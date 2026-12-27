package dev.likeazusa2.mekanismarmory.common.weapon;

import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.gun.GunMagazineVariant;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperData;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperItems;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import java.util.ArrayList;
import java.util.List;
import mekanism.api.Action;
import mekanism.common.content.qio.QIOFrequency;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** A bounded list of exact QIO keys. Never enumerate a frequency or normalize a player's stacks. */
public final class FieldSupplies {
    private FieldSupplies() { }

    public enum Weapon {
        RIFLE("AR01"), SNIPER("SR01"), PISTOL("SP01");

        public final String code;

        Weapon(String code) {
            this.code = code;
        }

        @Nullable
        public static Weapon of(ItemStack stack) {
            if (stack.getItem() instanceof MekaRifleItem) return RIFLE;
            if (stack.getItem() instanceof MekaSniperItem) return SNIPER;
            if (stack.getItem() instanceof MekaPistolItem) return PISTOL;
            return null;
        }

        public List<Page> pages() {
            return switch (this) {
                case RIFLE -> List.of(rifle(GunMagazineVariant.NORMAL), rifle(GunMagazineVariant.HIGH_CAPACITY));
                case SNIPER -> List.of(sniper());
                case PISTOL -> List.of(pistol());
            };
        }
    }

    public record Page(int capacity, List<Row> rows) { }

    public record Row(String label, int batch, List<ItemStack> keys) {
        private Row(String label, int batch, ItemStack... prototypes) {
            this(label, batch, distinct(prototypes));
        }

        private static List<ItemStack> distinct(ItemStack[] prototypes) {
            List<ItemStack> keys = new ArrayList<>();
            for (ItemStack stack : prototypes) {
                if (keys.stream().noneMatch(key -> ItemStack.isSameItemSameComponents(stack, key))) keys.add(stack);
            }
            return List.copyOf(keys);
        }

        public ItemStack icon() {
            return keys.getFirst();
        }

        long stored(QIOFrequency frequency) {
            long total = 0;
            for (ItemStack key : keys) total += frequency.getStored(key);
            return total;
        }

        int carried(Inventory bag) {
            int total = 0;
            for (ItemStack stack : bag.items) {
                if (matches(stack)) total += stack.getCount();
            }
            return total;
        }

        private boolean matches(ItemStack stack) {
            if (!stack.isEmpty()) {
                for (ItemStack key : keys) {
                    if (ItemStack.isSameItemSameComponents(stack, key)) return true;
                }
            }
            return false;
        }

        int deposit(Inventory bag, QIOFrequency frequency) {
            int remaining = batch;
            for (int slot = 0; slot < bag.items.size() && remaining > 0; slot++) {
                ItemStack stack = bag.items.get(slot);
                if (!matches(stack)) continue;
                int accepted = (int) frequency.massInsert(stack, Math.min(remaining, stack.getCount()), Action.EXECUTE);
                if (accepted > 0) {
                    stack.shrink(accepted);
                    if (stack.isEmpty()) bag.setItem(slot, ItemStack.EMPTY);
                    remaining -= accepted;
                }
            }
            return batch - remaining;
        }

        int withdraw(Inventory bag, QIOFrequency frequency) {
            int remaining = batch;
            for (ItemStack key : keys) {
                if (remaining == 0) break;
                int available = (int) Math.min(remaining, frequency.getStored(key));
                // Fill existing stacks first. Reserve space before extracting, including in creative mode.
                for (int pass = 0; pass < 2 && available > 0; pass++) {
                    for (int slot = 0; slot < bag.items.size() && available > 0; slot++) {
                        ItemStack stack = bag.items.get(slot);
                        if (pass == 0 ? !ItemStack.isSameItemSameComponents(stack, key) : !stack.isEmpty()) continue;
                        int room = Math.min(key.getMaxStackSize(), bag.getMaxStackSize()) - stack.getCount();
                        if (room <= 0) continue;
                        ItemStack taken = frequency.removeItem(key, Math.min(room, available));
                        if (taken.isEmpty()) break;
                        if (stack.isEmpty()) bag.setItem(slot, taken);
                        else stack.grow(taken.getCount());
                        available -= taken.getCount();
                        remaining -= taken.getCount();
                    }
                }
            }
            return batch - remaining;
        }
    }

    private static Page rifle(GunMagazineVariant variant) {
        List<Row> rows = new ArrayList<>();
        for (GunAmmoType type : GunAmmoType.values()) {
            rows.add(new Row(type.getSerializedName(), variant.capacity(), type.round()));
        }
        ItemStack empty = new ItemStack(variant.item());
        for (GunAmmoType type : GunAmmoType.values()) {
            ItemStack full = empty.copy();
            GunState.setAmmunition(full, type, variant.capacity());
            if (type == GunAmmoType.NORMAL) {
                ItemStack legacy = full.copy();
                legacy.remove(ArmoryGunData.GUN_AMMO_TYPE);
                rows.add(new Row("full_" + type.getSerializedName(), 1, full, legacy));
            } else {
                rows.add(new Row("full_" + type.getSerializedName(), 1, full));
            }
        }
        ItemStack spent = empty.copy();
        GunState.setRounds(spent, 0);
        rows.add(new Row("empty", 1, empty, spent));
        return new Page(variant.capacity(), List.copyOf(rows));
    }

    private static Page sniper() {
        int capacity = SniperMagazineItem.CAPACITY;
        List<Row> rows = new ArrayList<>();
        List<ItemStack> shells = new ArrayList<>();
        ItemStack empty = ArmorySniperItems.MEKA_SNIPER_MAGAZINE.asStack();
        shells.add(empty);
        ItemStack spent = empty.copy();
        SniperState.setRounds(spent, 0);
        shells.add(spent);
        for (SniperAmmoType type : SniperAmmoType.values()) {
            rows.add(new Row(type.getSerializedName(), capacity, new ItemStack(type.getRoundItem())));
        }
        for (SniperAmmoType type : SniperAmmoType.values()) {
            ItemStack magazine = empty.copy();
            SniperState.setAmmoType(magazine, type);
            shells.add(magazine.copy());
            SniperState.setRounds(magazine, 0);
            shells.add(magazine.copy());
            SniperState.setRounds(magazine, capacity);
            if (type == SniperAmmoType.defaultType()) {
                ItemStack legacy = magazine.copy();
                legacy.remove(ArmorySniperData.SNIPER_AMMO_TYPE);
                rows.add(new Row("full_" + type.getSerializedName(), 1, magazine, legacy));
            } else {
                rows.add(new Row("full_" + type.getSerializedName(), 1, magazine));
            }
        }
        rows.add(new Row("empty", 1, shells.toArray(ItemStack[]::new)));
        return new Page(capacity, List.copyOf(rows));
    }

    private static Page pistol() {
        ItemStack empty = ArmoryPistolItems.STAR_MAGAZINE.asStack();
        ItemStack full = empty.copy();
        PistolState.setRounds(full, PistolState.CAPACITY);
        return new Page(PistolState.CAPACITY, List.of(
              new Row("pulse", PistolState.CAPACITY, ArmoryPistolItems.STAR_PULSE.asStack()),
              new Row("full_pulse", 1, full), new Row("empty", 1, empty)));
    }
}
