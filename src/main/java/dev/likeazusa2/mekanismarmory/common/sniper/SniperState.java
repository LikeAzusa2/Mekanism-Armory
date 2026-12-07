package dev.likeazusa2.mekanismarmory.common.sniper;

import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperData;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import org.jetbrains.annotations.Nullable;

/** The loaded magazine is the only rounds store; readers never assign a weapon identity. */
public final class SniperState {
    private SniperState() {
    }

    public static SniperAmmoType getAmmoType(ItemStack rifleOrMagazine) {
        ItemStack magazine = rifleOrMagazine.getItem() instanceof SniperMagazineItem ? rifleOrMagazine : getMagazine(rifleOrMagazine);
        return magazine.isEmpty() || getRounds(magazine) == 0 && rifleOrMagazine.getItem() instanceof MekaSniperItem
              ? getAmmoPreference(rifleOrMagazine) : magazine.getOrDefault(ArmorySniperData.SNIPER_AMMO_TYPE, SniperAmmoType.STARPIERCER);
    }

    public static void setAmmoType(ItemStack rifleOrMagazine, SniperAmmoType type) {
        java.util.Objects.requireNonNull(type);
        if (rifleOrMagazine.getItem() instanceof SniperMagazineItem) {
            SniperAmmoType previous = getAmmoType(rifleOrMagazine);
            if (getRounds(rifleOrMagazine) > 0 && previous != type) throw new IllegalArgumentException("Cannot change a nonempty sniper magazine's ammo identity");
            rifleOrMagazine.set(ArmorySniperData.SNIPER_AMMO_TYPE, type);
        } else {
            requireWeapon(rifleOrMagazine);
            ItemStack magazine = getMagazine(rifleOrMagazine);
            if (magazine.isEmpty()) {
                setAmmoPreference(rifleOrMagazine, type);
            } else {
                setAmmoType(magazine, type);
                setMagazine(rifleOrMagazine, magazine);
            }
        }
    }

    public static SniperAmmoType getAmmoPreference(ItemStack stack) {
        return stack.getOrDefault(ArmorySniperData.SNIPER_AMMO_PREFERENCE, SniperAmmoType.STARPIERCER);
    }

    public static void setAmmoPreference(ItemStack stack, SniperAmmoType type) {
        requireWeapon(stack);
        stack.set(ArmorySniperData.SNIPER_AMMO_PREFERENCE, java.util.Objects.requireNonNull(type));
    }

    public static int getRounds(ItemStack rifleOrMagazine) {
        ItemStack magazine = rifleOrMagazine.getItem() instanceof SniperMagazineItem ? rifleOrMagazine : getMagazine(rifleOrMagazine);
        if (magazine.isEmpty()) {
            return 0;
        }
        int rounds = magazine.getOrDefault(ArmorySniperData.SNIPER_ROUNDS, 0);
        checkRounds(rounds);
        return rounds;
    }

    public static void setRounds(ItemStack rifleOrMagazine, int rounds) {
        checkRounds(rounds);
        if (rifleOrMagazine.getItem() instanceof SniperMagazineItem) {
            rifleOrMagazine.set(ArmorySniperData.SNIPER_ROUNDS, rounds);
        } else {
            ItemStack magazine = getMagazine(rifleOrMagazine);
            if (magazine.isEmpty()) {
                if (rounds != 0) {
                    throw new IllegalArgumentException("Cannot put sniper rounds into an absent magazine");
                }
                return;
            }
            setRounds(magazine, rounds);
            setMagazine(rifleOrMagazine, magazine);
        }
    }

    public static ItemStack getMagazine(ItemStack stack) {
        if (!(stack.getItem() instanceof MekaSniperItem)) {
            return ItemStack.EMPTY;
        }
        ItemContainerContents contents = stack.getOrDefault(ArmorySniperData.SNIPER_LOADED, ItemContainerContents.EMPTY);
        if (contents.getSlots() > 1) {
            throw new IllegalArgumentException("Invalid sniper magazine slot count");
        }
        ItemStack magazine = contents.getSlots() == 0 ? ItemStack.EMPTY : contents.getStackInSlot(0);
        checkMagazine(magazine);
        return magazine.copy();
    }

    public static void setMagazine(ItemStack stack, ItemStack magazine) {
        requireWeapon(stack);
        checkMagazine(magazine);
        stack.set(ArmorySniperData.SNIPER_LOADED, magazine.isEmpty() ? ItemContainerContents.EMPTY
              : ItemContainerContents.fromItems(List.of(magazine.copy())));
    }

    @Nullable
    public static UUID getWeaponId(ItemStack stack) {
        return stack.getItem() instanceof MekaSniperItem ? stack.get(ArmorySniperData.SNIPER_WEAPON_ID) : null;
    }

    /** Server-side mutation only. */
    public static UUID ensureWeaponId(ItemStack stack) {
        requireWeapon(stack);
        UUID id = getWeaponId(stack);
        if (id == null) {
            id = UUID.randomUUID();
            stack.set(ArmorySniperData.SNIPER_WEAPON_ID, id);
        }
        return id;
    }

    public static long getReadyUntil(ItemStack stack) {
        long ready = stack.getOrDefault(ArmorySniperData.SNIPER_READY_UNTIL, 0L);
        if (ready < 0) {
            throw new IllegalArgumentException("Negative sniper recovery timestamp");
        }
        return ready;
    }

    public static void setReadyUntil(ItemStack stack, long tick) {
        requireWeapon(stack);
        if (tick < 0) {
            throw new IllegalArgumentException("Negative sniper recovery timestamp");
        }
        stack.set(ArmorySniperData.SNIPER_READY_UNTIL, tick);
    }

    private static void checkRounds(int rounds) {
        if (rounds < 0 || rounds > SniperMagazineItem.CAPACITY) {
            throw new IllegalArgumentException("Sniper rounds outside 0..5: " + rounds);
        }
    }

    private static void checkMagazine(ItemStack magazine) {
        if (!magazine.isEmpty() && (!(magazine.getItem() instanceof SniperMagazineItem) || magazine.getCount() != 1)) {
            throw new IllegalArgumentException("Expected one sniper magazine");
        }
        if (!magazine.isEmpty()) {
            checkRounds(magazine.getOrDefault(ArmorySniperData.SNIPER_ROUNDS, 0));
        }
    }

    private static void requireWeapon(ItemStack stack) {
        if (!(stack.getItem() instanceof MekaSniperItem)) {
            throw new IllegalArgumentException("Expected a Meka sniper");
        }
    }
}
