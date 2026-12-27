package dev.likeazusa2.mekanismarmory.common.recipe;

import java.util.Arrays;
import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeInput;
import net.neoforged.neoforge.common.crafting.SizedIngredient;

/** Counted matching for the machine, its material hints and the player's supply button. */
public final class IndustryMaterials {
    private final RecipeInput input;
    private final List<SizedIngredient> ingredients;
    private final int[] used;
    private final int[] missing;
    private final boolean[][] accepts;
    private final int[][] assigned;
    private final boolean[] visiting;

    public IndustryMaterials(List<SizedIngredient> ingredients, RecipeInput input, int batches) {
        this.input = input;
        this.ingredients = ingredients;
        used = new int[input.size()];
        missing = new int[ingredients.size()];
        accepts = new boolean[ingredients.size()][input.size()];
        assigned = new int[ingredients.size()][input.size()];
        visiting = new boolean[ingredients.size()];
        for (int i = 0; i < ingredients.size(); i++) {
            SizedIngredient ingredient = ingredients.get(i);
            missing[i] = required(i, batches);
            for (int slot = 0; slot < input.size(); slot++) {
                ItemStack stack = input.getItem(slot);
                accepts[i][slot] = !stack.isEmpty() && ingredient.ingredient().test(stack);
            }
        }
    }

    private int required(int index, int batches) {
        return (int) Math.min(Integer.MAX_VALUE, (long) ingredients.get(index).count() * batches);
    }

    /** Reuse the ingredient tests while trying different batch counts against the same unmodified slots. */
    public IndustryMaterials reset(int batches) {
        Arrays.fill(used, 0);
        for (int i = 0; i < missing.length; i++) {
            missing[i] = required(i, batches);
            Arrays.fill(assigned[i], 0);
        }
        return this;
    }

    /** Match machine slots first, then extend the same assignment into the backpack if needed. */
    public IndustryMaterials match(int end) {
        for (int i = 0; i < missing.length; i++) {
            while (missing[i] > 0) {
                Arrays.fill(visiting, false);
                int found = reserve(i, missing[i], end);
                if (found == 0) break;
                missing[i] -= found;
            }
        }
        return this;
    }

    // An item shared by a tag and an exact ingredient may have to change owners. Search for
    // a replacement before giving it up. Each successful path moves a stack count at once.
    private int reserve(int i, int amount, int end) {
        visiting[i] = true;
        for (int slot = 0; slot < end; slot++) {
            if (!accepts[i][slot]) continue;
            int take = Math.min(amount, input.getItem(slot).getCount() - used[slot]);
            if (take > 0) {
                assigned[i][slot] += take;
                used[slot] += take;
                return take;
            }
        }
        for (int slot = 0; slot < end; slot++) {
            if (!accepts[i][slot]) continue;
            for (int other = 0; other < missing.length; other++) {
                if (visiting[other] || assigned[other][slot] == 0) continue;
                int moved = reserve(other, Math.min(amount, assigned[other][slot]), end);
                if (moved > 0) {
                    assigned[other][slot] -= moved;
                    assigned[i][slot] += moved;
                    return moved;
                }
            }
        }
        return 0;
    }

    public int missing(int ingredient) {
        return missing[ingredient];
    }

    public boolean complete() {
        for (int count : missing) if (count != 0) return false;
        return true;
    }

    public int used(int slot) {
        return used[slot];
    }

    int[] consumption() {
        return complete() ? used : null;
    }
}
