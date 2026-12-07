package dev.likeazusa2.mekanismarmory.common.machine;

import java.util.ArrayList;
import java.util.List;
import mekanism.api.inventory.IInventorySlot;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** Persisted operation snapshot. Materials remain in inventory until an atomic completion. */
public record ArmoryIndustryJob(ResourceLocation program, int ticks, List<ItemStack> ingredients, List<ItemStack> outputs) {
    public ArmoryIndustryJob {
        ingredients = ingredients.stream().map(ItemStack::copy).toList();
        outputs = outputs.stream().map(ItemStack::copy).toList();
        if (ticks < 1 || ingredients.isEmpty() || outputs.isEmpty() || outputs.stream().allMatch(ItemStack::isEmpty)) {
            throw new IllegalArgumentException("Invalid industrial job");
        }
    }

    public boolean validInputs(List<? extends IInventorySlot> slots) {
        if (ingredients.size() != slots.size()) {
            return false;
        }
        for (int i = 0; i < ingredients.size(); i++) {
            ItemStack expected = ingredients.get(i);
            ItemStack actual = slots.get(i).getStack();
            if (!expected.isEmpty() && (actual.getCount() < expected.getCount()
                  || !ItemStack.isSameItemSameComponents(expected, actual))) {
                return false;
            }
        }
        return true;
    }

    public boolean sameOperation(ArmoryIndustryJob other) {
        return other != null && program.equals(other.program) && ticks == other.ticks
              && sameStacks(ingredients, other.ingredients) && sameStacks(outputs, other.outputs);
    }

    private static boolean sameStacks(List<ItemStack> a, List<ItemStack> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!ItemStack.matches(a.get(i), b.get(i))) {
                return false;
            }
        }
        return true;
    }

    public CompoundTag save(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putString("program", program.toString());
        tag.putInt("ticks", ticks);
        tag.put("ingredients", saveStacks(registries, ingredients));
        tag.put("outputs", saveStacks(registries, outputs));
        return tag;
    }

    private static ListTag saveStacks(HolderLookup.Provider registries, List<ItemStack> stacks) {
        ListTag list = new ListTag();
        for (ItemStack stack : stacks) {
            list.add(stack.saveOptional(registries));
        }
        return list;
    }

    public static ArmoryIndustryJob load(HolderLookup.Provider registries, CompoundTag tag) {
        return new ArmoryIndustryJob(ResourceLocation.parse(tag.getString("program")), tag.getInt("ticks"),
              loadStacks(registries, tag.getList("ingredients", Tag.TAG_COMPOUND)),
              loadStacks(registries, tag.getList("outputs", Tag.TAG_COMPOUND)));
    }

    private static List<ItemStack> loadStacks(HolderLookup.Provider registries, ListTag list) {
        List<ItemStack> stacks = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            if (entry.isEmpty()) {
                stacks.add(ItemStack.EMPTY);
            } else {
                stacks.add(ItemStack.parse(registries, entry).orElseThrow(() -> new IllegalArgumentException("Corrupt industrial job item")));
            }
        }
        return stacks;
    }
}
