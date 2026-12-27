package dev.likeazusa2.mekanismarmory.common.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryTile.Status;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import mekanism.api.inventory.IInventorySlot;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** Component-preserving fill/unload plans shared by server processing and conservation tests. */
public final class ArmoryMagazineOperations {
    public static final ResourceLocation FILL = MekanismArmory.id("fill_magazine");
    public static final ResourceLocation UNLOAD = MekanismArmory.id("unload_magazine");

    private static final int SETUP_TICKS = 20;
    private static final int TICKS_PER_ROUND = 2;

    // A waiting assembler checks the same inputs each tick. Reuse the failure results.
    record Plan(ArmoryIndustryJob job, Status issue) {
        private static final Plan INVALID = new Plan(null, Status.MISSING_MATERIALS);
        private static final Plan NO_MAGAZINE = new Plan(null, Status.NO_MAGAZINE);
        private static final Plan MULTIPLE_MAGAZINES = new Plan(null, Status.MULTIPLE_MAGAZINES);
        private static final Plan MAGAZINE_FULL = new Plan(null, Status.MAGAZINE_FULL);
        private static final Plan MAGAZINE_EMPTY = new Plan(null, Status.MAGAZINE_EMPTY);
        private static final Plan NO_ROUNDS = new Plan(null, Status.NO_ROUNDS);
        private static final Plan AMMO_MISMATCH = new Plan(null, Status.AMMO_MISMATCH);
    }

    private ArmoryMagazineOperations() {
    }

    private static int ticks(int amount) {
        return SETUP_TICKS + TICKS_PER_ROUND * amount;
    }

    public static int plannedRounds(int baseTicks) {
        return Math.max(0, baseTicks - SETUP_TICKS) / TICKS_PER_ROUND;
    }

    public static boolean isMagazine(ItemStack stack) {
        return stack.getItem() instanceof GunMagazineItem || stack.getItem() instanceof SniperMagazineItem
              || stack.is(ArmoryPistolItems.STAR_MAGAZINE);
    }

    static boolean isRound(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.is(ArmoryPistolItems.STAR_PULSE) || stack.is(ArmoryGunItems.NORMAL_ROUND)
              || stack.is(ArmoryGunItems.ARMOR_PIERCING_ROUND) || stack.is(ArmoryGunItems.EXPLOSIVE_ROUND)) return true;
        for (SniperAmmoType type : SniperAmmoType.values()) if (type.matchesRound(stack)) return true;
        return false;
    }

    public static ArmoryIndustryJob plan(ResourceLocation program, List<? extends IInventorySlot> inputs) {
        return evaluate(program, inputs).job();
    }

    static Plan evaluate(ResourceLocation program, List<? extends IInventorySlot> inputs) {
        if (!program.equals(FILL) && !program.equals(UNLOAD)) {
            return Plan.INVALID;
        }
        int magazineIndex = -1;
        boolean hasRounds = false;
        for (int i = 0; i < inputs.size(); i++) {
            ItemStack stack = inputs.get(i).getStack();
            if (isMagazine(stack)) {
                if (magazineIndex != -1 || stack.getCount() != 1) {
                    return Plan.MULTIPLE_MAGAZINES;
                }
                magazineIndex = i;
            } else if (!hasRounds && program.equals(FILL) && isRound(stack)) {
                hasRounds = true;
            }
        }
        if (magazineIndex == -1) {
            return Plan.NO_MAGAZINE;
        }
        ItemStack magazine = inputs.get(magazineIndex).getStack();
        boolean sniper = magazine.getItem() instanceof SniperMagazineItem;
        boolean pistol = magazine.is(ArmoryPistolItems.STAR_MAGAZINE);
        if (pistol && !PistolState.isMagazine(magazine)) {
            return Plan.INVALID;
        }
        int rounds = pistol ? PistolState.rounds(magazine) : sniper ? SniperState.getRounds(magazine) : GunState.getRounds(magazine);
        int capacity = pistol ? PistolState.CAPACITY : sniper ? SniperMagazineItem.CAPACITY : ((GunMagazineItem) magazine.getItem()).capacity();
        if (rounds < 0 || rounds > capacity) {
            return Plan.INVALID;
        }
        if (program.equals(UNLOAD)) {
            if (rounds == 0) return Plan.MAGAZINE_EMPTY;
        } else {
            if (rounds == capacity) return Plan.MAGAZINE_FULL;
            if (!hasRounds) return Plan.NO_ROUNDS;
        }
        List<ItemStack> consumed = new ArrayList<>(Collections.nCopies(inputs.size(), ItemStack.EMPTY));
        consumed.set(magazineIndex, magazine.copyWithCount(1));
        ItemStack result = magazine.copyWithCount(1);
        GunAmmoType rifleType = sniper || pistol ? null : GunState.getAmmoType(magazine);
        ItemStack roundItem = pistol ? ArmoryPistolItems.STAR_PULSE.asStack() : sniper ? new ItemStack(SniperState.getAmmoType(magazine).getRoundItem())
              : rifleType == null ? ItemStack.EMPTY : rifleType.round();
        if (program.equals(UNLOAD)) {
            setRounds(result, sniper, 0);
            return new Plan(new ArmoryIndustryJob(program, ticks(rounds), consumed, List.of(result, roundItem.copyWithCount(rounds))), null);
        }
        // An empty sniper magazine adopts the first available round identity. Loaded identity is immutable.
        if (sniper && rounds == 0) {
            for (int i = 0; i < inputs.size(); i++) {
                ItemStack stack = inputs.get(i).getStack();
                boolean found = false;
                for (SniperAmmoType type : SniperAmmoType.values()) {
                    if (type.matchesRound(stack)) {
                        SniperState.setAmmoType(result, type);
                        roundItem = new ItemStack(type.getRoundItem());
                        found = true;
                        break;
                    }
                }
                if (found) {
                    break;
                }
            }
        }
        if (!sniper && !pistol && rounds == 0) {
            for (var input : inputs) {
                GunAmmoType candidate = GunAmmoType.forRound(input.getStack());
                if (candidate != null) {
                    rifleType = candidate;
                    roundItem = candidate.round();
                    break;
                }
            }
        }
        int loaded = 0;
        for (int i = 0; i < inputs.size() && loaded < capacity - rounds; i++) {
            ItemStack stack = inputs.get(i).getStack();
            if (i != magazineIndex && stack.is(roundItem.getItem())) {
                int amount = Math.min(stack.getCount(), capacity - rounds - loaded);
                consumed.set(i, stack.copyWithCount(amount));
                loaded += amount;
            }
        }
        if (loaded == 0) {
            return Plan.AMMO_MISMATCH;
        }
        if (pistol || sniper) {
            setRounds(result, sniper, rounds + loaded);
        } else {
            GunState.setAmmunition(result, rifleType, rounds + loaded);
        }
        return new Plan(new ArmoryIndustryJob(program, ticks(loaded), consumed, List.of(result, ItemStack.EMPTY)), null);
    }

    private static void setRounds(ItemStack stack, boolean sniper, int rounds) {
        if (stack.is(ArmoryPistolItems.STAR_MAGAZINE)) {
            PistolState.setRounds(stack, rounds);
        } else if (sniper) {
            SniperState.setRounds(stack, rounds);
        } else {
            GunState.setRounds(stack, rounds);
        }
    }
}
