package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData;
import java.util.ArrayList;
import java.util.List;
import mekanism.api.annotations.NothingNullByDefault;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * Static read/write accessor of the persisted state of a Meka-Rifle and of its magazines.
 *
 * <p>The state is stored in four independent native data components:
 * <ul>
 *     <li>the firing {@link GunMode mode},</li>
 *     <li>the integer number of loaded rounds,</li>
 *     <li>the ammunition identity of a nonempty magazine,</li>
 *     <li>the loaded consumables, a native {@link ItemContainerContents} with three fixed slots.</li>
 * </ul>
 * The slot indices are the constants {@link #MAGAZINE}, {@link #RADIATION_CANISTER} and {@link #ACID_CANISTER}. Each slot
 * keeps its own item independently, so a rifle can hold a magazine and both canisters at the same time, and each keeps its
 * own component data (for example the rounds of a magazine or the chemical of a canister).
 *
 * <h2>Mutability</h2>
 * {@link ItemContainerContents} and {@link ItemStack} are mutable, so every getter returns a defensive copy and every setter
 * commits a fresh container back onto the stack. A caller that reads {@link #getLoaded(ItemStack, int)} may freely mutate the
 * returned copy and then {@link #setLoaded(ItemStack, int, ItemStack) commit} it; a caller that only reads never observes a
 * shared instance that another caller could mutate underneath it.
 *
 * <h2>Rounds</h2>
 * The rounds are always validated against the capacity of the relevant magazine. A loose magazine item reports and stores its
 * own rounds bounded by its own {@link GunMagazineItem#capacity() capacity}. For a rifle the loaded magazine is the single
 * authoritative rounds store: {@link #getRounds(ItemStack)} reads the rounds of the magazine in {@link #MAGAZINE} and
 * {@link #setRounds(ItemStack, int)} writes them back to that magazine and commits it, so a rifle with no magazine holds no
 * rounds and a magazine swap can never revive a count stored only on the rifle. A stored value that is negative or above the
 * capacity is never trusted as-is. A magazine slot that is empty or holds a foreign item reports {@code 0} and is never read
 * recursively: the fallback resolves the loaded item exactly once instead of delegating a second time.
 *
 * <h2>Mode</h2>
 * {@link #getMode(ItemStack)} returns the effective mode: the stored value when that mode is currently available, otherwise
 * {@link GunMode#LASER}. The stored value itself is not rewritten, so the native mode component codec keeps round tripping
 * whatever was saved.
 */
@NothingNullByDefault
public final class GunState {

    /**
     * Loaded slot index of the magazine.
     */
    public static final int MAGAZINE = 0;

    /**
     * Loaded slot index of the radiation canister.
     */
    public static final int RADIATION_CANISTER = 1;

    /**
     * Loaded slot index of the acid canister.
     */
    public static final int ACID_CANISTER = 2;

    /**
     * Number of loaded slots of a rifle.
     */
    public static final int SLOT_COUNT = 3;

    private GunState() {
    }

    /**
     * {@return the effective firing mode of the stack, resolved to {@link GunMode#LASER} when no valid and currently
     * available mode is stored}
     *
     * <p>This is the single mode every common consumer (combat actions, the HUD, the rifle item itself) must use: a stored
     * mode whose unit is missing, disabled or tuned to its inert value is never reported, so the contract rule "invalid or
     * unavailable selection resolves to LASER" holds for all of them, not only for the native item accessor. The raw stored
     * value stays untouched in the {@link ArmoryGunData#GUN_MODE gun_mode} component, so native save data and the native
     * stream codec keep carrying exactly what was written.
     *
     * @param stack rifle stack
     */
    public static GunMode getMode(ItemStack stack) {
        GunMode mode = stack.get(ArmoryGunData.GUN_MODE);
        return mode != null && GunModules.isModeAvailable(stack, mode) ? mode : GunMode.LASER;
    }

    /**
     * Stores the firing mode of the stack.
     *
     * <p>The value is stored as given; an unavailable mode is resolved to {@link GunMode#LASER} by every reader through
     * {@link #getMode(ItemStack)}.
     *
     * @param stack rifle stack
     * @param mode  new firing mode, never {@code null}
     */
    public static void setMode(ItemStack stack, GunMode mode) {
        stack.set(ArmoryGunData.GUN_MODE, mode == null ? GunMode.LASER : mode);
    }

    /**
     * {@return a defensive copy of the item loaded in the given slot, or {@link ItemStack#EMPTY} when the slot is empty or
     * out of range}
     *
     * @param stack rifle stack
     * @param slot  loaded slot index, {@link #MAGAZINE}, {@link #RADIATION_CANISTER} or {@link #ACID_CANISTER}
     */
    public static ItemStack getLoaded(ItemStack stack, int slot) {
        if (slot < 0 || slot >= SLOT_COUNT) {
            return ItemStack.EMPTY;
        }
        return readSlot(loadedContents(stack), slot);
    }

    /**
     * Commits the given item into the given loaded slot. The whole container is rebuilt and written back, so the other slots
     * are preserved and the caller's stack is never shared with the stored state.
     *
     * @param stack rifle stack
     * @param slot  loaded slot index, {@link #MAGAZINE}, {@link #RADIATION_CANISTER} or {@link #ACID_CANISTER}
     * @param value item to store, {@link ItemStack#EMPTY} to clear the slot
     */
    public static void setLoaded(ItemStack stack, int slot, ItemStack value) {
        if (slot < 0 || slot >= SLOT_COUNT) {
            return;
        }
        ItemContainerContents contents = loadedContents(stack);
        List<ItemStack> slots = new ArrayList<>(SLOT_COUNT);
        for (int index = 0; index < SLOT_COUNT; index++) {
            slots.add(index == slot ? (value == null ? ItemStack.EMPTY : value.copy()) : readSlot(contents, index));
        }
        stack.set(ArmoryGunData.GUN_LOADED, ItemContainerContents.fromItems(slots));
    }

    /**
     * {@return the number of rounds currently loaded, validated against the relevant magazine capacity}
     *
     * <p>The loaded magazine is the single authoritative rounds store. For a loose magazine item this is the rounds stored on
     * the magazine itself, clamped to its own capacity. For a rifle this is the rounds of the magazine in {@link #MAGAZINE},
     * clamped to <em>that</em> magazine's capacity, which is exactly the count combat reads and writes on the loaded magazine;
     * a rifle with no magazine loaded reports {@code 0}, because an absent magazine holds no rounds and a count stored only on
     * the rifle could otherwise reappear after a magazine swap.
     *
     * @param stack rifle or magazine stack
     */
    public static int getRounds(ItemStack stack) {
        if (stack.getItem() instanceof GunMagazineItem magazine) {
            int stored = storedRounds(stack);
            return stored < 0 ? 0 : Math.min(stored, magazine.capacity());
        }
        ItemStack loadedMagazine = getLoaded(stack, MAGAZINE);
        if (loadedMagazine.getItem() instanceof GunMagazineItem magazine) {
            int stored = storedRounds(loadedMagazine);
            return stored < 0 ? 0 : Math.min(stored, magazine.capacity());
        }
        //No magazine loaded, or an invalid item in the magazine slot: the rifle holds no rounds
        return 0;
    }

    /**
     * Stores the number of loaded rounds, clamped to the capacity of the authoritative magazine.
     *
     * <p>For a loose magazine item the value is stored on the magazine itself, clamped to its own capacity. For a rifle the
     * value is written to the magazine loaded in {@link #MAGAZINE}, clamped to that magazine's capacity, and the modified copy
     * is committed back through {@link #setLoaded(ItemStack, int, ItemStack)}, so the magazine stays the single source of
     * truth and both {@code getRounds} overloads agree. A rifle with no magazine loaded stores nothing. A negative value
     * stores zero.
     *
     * @param stack  rifle or magazine stack
     * @param rounds number of rounds to store
     */
    public static void setRounds(ItemStack stack, int rounds) {
        if (stack.getItem() instanceof GunMagazineItem magazine) {
            int clamped = rounds < 0 ? 0 : Math.min(rounds, magazine.capacity());
            setAmmunition(stack, clamped == 0 ? null : java.util.Objects.requireNonNullElse(getAmmoType(stack), GunAmmoType.NORMAL), clamped);
            return;
        }
        ItemStack loadedMagazine = getLoaded(stack, MAGAZINE);
        if (loadedMagazine.getItem() instanceof GunMagazineItem) {
            setRounds(loadedMagazine, rounds);
            setLoaded(stack, MAGAZINE, loadedMagazine);
        }
    }

    /**
     * {@return the maximum number of rounds the stack can currently hold}
     *
     * <p>A loose magazine item is bounded by its own {@link GunMagazineItem#capacity() capacity}. A rifle is bounded by the
     * capacity of the magazine loaded in {@link #MAGAZINE}, or zero when no magazine is loaded.
     *
     * @param stack rifle or magazine stack
     */
    public static int maxRounds(ItemStack stack) {
        if (stack.getItem() instanceof GunMagazineItem magazine) {
            return magazine.capacity();
        }
        ItemStack loadedMagazine = getLoaded(stack, MAGAZINE);
        if (loadedMagazine.getItem() instanceof GunMagazineItem magazine) {
            return magazine.capacity();
        }
        return 0;
    }

    /**
     * {@return the ammunition identity of the authoritative magazine, or null when it is empty}
     *
     * @param stack rifle or magazine stack
     */
    @org.jetbrains.annotations.Nullable
    public static GunAmmoType getAmmoType(ItemStack stack) {
        ItemStack magazine = stack.getItem() instanceof GunMagazineItem ? stack : getLoaded(stack, MAGAZINE);
        if (!(magazine.getItem() instanceof GunMagazineItem) || getRounds(magazine) == 0) return null;
        // Legacy normal magazines predate the component. The other old IDs migrate before native decoding.
        return magazine.getOrDefault(ArmoryGunData.GUN_AMMO_TYPE, GunAmmoType.NORMAL);
    }

    /** Write identity and count together. Nonempty magazines cannot be converted to another ammunition. */
    public static void setAmmunition(ItemStack stack, @org.jetbrains.annotations.Nullable GunAmmoType type, int rounds) {
        if (!(stack.getItem() instanceof GunMagazineItem magazineItem)) {
            ItemStack magazine = getLoaded(stack, MAGAZINE);
            if (magazine.getItem() instanceof GunMagazineItem) {
                setAmmunition(magazine, type, rounds);
                setLoaded(stack, MAGAZINE, magazine);
            }
            return;
        }
        int amount = Math.clamp(rounds, 0, magazineItem.capacity());
        if (amount > 0) {
            if (type == null) throw new IllegalArgumentException("Loaded rifle magazine requires ammunition identity");
            GunAmmoType current = getAmmoType(stack);
            if (current != null && current != type) throw new IllegalArgumentException("Cannot mix rifle ammunition");
            stack.set(ArmoryGunData.GUN_AMMO_TYPE, type);
        } else {
            stack.remove(ArmoryGunData.GUN_AMMO_TYPE);
        }
        stack.set(ArmoryGunData.GUN_ROUNDS, amount);
    }

    private static int storedRounds(ItemStack stack) {
        Integer rounds = stack.get(ArmoryGunData.GUN_ROUNDS);
        return rounds == null ? 0 : rounds;
    }

    /**
     * {@return the loaded contents of the stack, or {@link ItemContainerContents#EMPTY} when none is stored}
     *
     * @param stack rifle stack
     */
    private static ItemContainerContents loadedContents(ItemStack stack) {
        ItemContainerContents contents = stack.get(ArmoryGunData.GUN_LOADED);
        return contents == null ? ItemContainerContents.EMPTY : contents;
    }

    /**
     * {@return a defensive copy of the item in the given slot of the container, or {@link ItemStack#EMPTY}}
     *
     * @param contents loaded contents
     * @param slot     slot index
     */
    private static ItemStack readSlot(ItemContainerContents contents, int slot) {
        if (slot < 0 || slot >= contents.getSlots()) {
            return ItemStack.EMPTY;
        }
        ItemStack stored = contents.getStackInSlot(slot);
        return stored.isEmpty() ? ItemStack.EMPTY : stored.copy();
    }
}
