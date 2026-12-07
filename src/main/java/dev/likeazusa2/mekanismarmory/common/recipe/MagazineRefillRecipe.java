package dev.likeazusa2.mekanismarmory.common.recipe;

import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunRecipes;
import mekanism.api.annotations.NothingNullByDefault;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

/**
 * Special crafting recipe that refills one magazine with rounds from the crafting grid.
 *
 * <p>The grid must contain exactly one magazine (of any ammunition mode) that is not yet full, and one or more round item
 * stacks, every one of them compatible with that magazine's ammunition mode. No other item may be present. Each occupied
 * round slot contributes exactly one consumed round, matching the vanilla rule that a crafting grid decrements one item per
 * occupied slot. The recipe only matches when the number of occupied round slots does not exceed the magazine's remaining
 * capacity, so surplus rounds are never destroyed and the result can never exceed the capacity.
 *
 * <p>The result is the exact starting magazine item with all of its components preserved; only the consumed rounds are added.
 * Consuming one round per occupied slot is done entirely by the native crafting result slot, which removes one item from each
 * occupied input slot before merging remainders. {@link #getRemainingItems(CraftingInput)} therefore returns all empty slots so
 * no round is duplicated, and vanilla keeps whatever is left of each partly used stack, so no surplus is lost either. A single
 * round in a slot is consumed by the native removal, and every occupied slot contributes exactly one round, never a whole
 * stack.
 */
@NothingNullByDefault
public class MagazineRefillRecipe extends CustomRecipe {

    public MagazineRefillRecipe(CraftingBookCategory category) {
        super(category);
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return plan(input) != null;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider provider) {
        Plan plan = plan(input);
        if (plan == null) {
            return ItemStack.EMPTY;
        }
        ItemStack result = plan.magazine.copyWithCount(1);
        GunState.setAmmunition(result, plan.ammoType, plan.startRounds + plan.roundSlots);
        return result;
    }

    /**
     * {@return the grid contents that survive the craft}
     *
     * <p>Every slot stays {@link ItemStack#EMPTY}, which is what a special crafting recipe must return here. The native
     * {@code ResultSlot.onTake} already removes exactly one item from each non-empty input slot before it merges these
     * remainders, and vanilla then keeps whatever is left of a stack in the grid. Returning the consumed round stacks here
     * would therefore duplicate them: a slot of {@code 64} rounds would lose its one consumed round to the native removal and
     * still get {@code 63} back from this list, and a slot of {@code 1} round would come back as a whole round while its
     * consumed round also lands in the magazine. The magazine slot is consumed into the result and likewise contributes
     * nothing.
     */
    @Override
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input) {
        return NonNullList.withSize(input.size(), ItemStack.EMPTY);
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        //At least two slots are needed: the magazine and one round stack.
        return width * height >= 2;
    }

    @Override
    public boolean isIncomplete() {
        return false;
    }

    @NotNull
    @Override
    public RecipeSerializer<?> getSerializer() {
        return ArmoryGunRecipes.MAGAZINE_REFILL.get();
    }

    /**
     * Analyses the crafting grid into a refill plan, or {@code null} when the grid is not a valid refill.
     *
     * @param input crafting grid
     *
     * @return the refill plan, or {@code null}
     */
    private static Plan plan(CraftingInput input) {
        ItemStack magazine = ItemStack.EMPTY;
        int magazineSlot = -1;
        int roundSlots = 0;
        for (int i = 0, slots = input.size(); i < slots; i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (stack.getItem() instanceof GunMagazineItem magazineItem) {
                if (!magazine.isEmpty()) {
                    //More than one magazine: not a refill.
                    return null;
                }
                magazine = stack;
                magazineSlot = i;
            } else {
                roundSlots++;
            }
        }
        if (magazine.isEmpty() || magazineSlot < 0 || magazine.getCount() != 1) {
            return null;
        }
        GunMagazineItem magazineItem = (GunMagazineItem) magazine.getItem();
        int capacity = magazineItem.capacity();
        int startRounds = GunState.getRounds(magazine);
        if (startRounds >= capacity) {
            //A full magazine cannot be refilled.
            return null;
        }
        GunAmmoType ammoType = GunState.getAmmoType(magazine);
        // Every round must have the same identity; an empty shell adopts it once.
        for (int i = 0, slots = input.size(); i < slots; i++) {
            ItemStack stack = input.getItem(i);
            if (stack.isEmpty() || i == magazineSlot) {
                continue;
            }
            GunAmmoType candidate = GunAmmoType.forRound(stack);
            if (candidate == null || (ammoType != null && candidate != ammoType)) {
                //Wrong ammo or a foreign item: not a refill.
                return null;
            }
            ammoType = candidate;
        }
        if (roundSlots <= 0) {
            return null;
        }
        if (startRounds + roundSlots > capacity) {
            //Would exceed capacity: reject so surplus rounds are never destroyed.
            return null;
        }
        return new Plan(magazine, magazineSlot, startRounds, roundSlots, ammoType);
    }

    /**
     * Resolved refill plan.
     *
     * @param magazine    starting magazine stack
     * @param magazineSlot slot index of the magazine
     * @param startRounds starting rounds of the magazine
     * @param roundSlots  number of occupied round slots, i.e. the number of rounds to add
     */
    private record Plan(ItemStack magazine, int magazineSlot, int startRounds, int roundSlots, GunAmmoType ammoType) {
    }
}
