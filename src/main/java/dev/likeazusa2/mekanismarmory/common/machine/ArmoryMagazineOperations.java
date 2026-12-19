package dev.likeazusa2.mekanismarmory.common.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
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

    private ArmoryMagazineOperations() {
    }

    public static boolean isMagazine(ItemStack stack) {
        return stack.getItem() instanceof GunMagazineItem || stack.getItem() instanceof SniperMagazineItem
              || stack.is(ArmoryPistolItems.STAR_MAGAZINE);
    }

    public static ArmoryIndustryJob plan(ResourceLocation program, List<? extends IInventorySlot> inputs) {
        if (!program.equals(FILL) && !program.equals(UNLOAD)) {
            return null;
        }
        int magazineIndex = -1;
        for (int i = 0; i < inputs.size(); i++) {
            ItemStack stack = inputs.get(i).getStack();
            if (isMagazine(stack)) {
                if (magazineIndex != -1 || stack.getCount() != 1) {
                    return null;
                }
                magazineIndex = i;
            }
        }
        if (magazineIndex == -1) {
            return null;
        }
        ItemStack magazine = inputs.get(magazineIndex).getStack();
        boolean sniper = magazine.getItem() instanceof SniperMagazineItem;
        boolean pistol = magazine.is(ArmoryPistolItems.STAR_MAGAZINE);
        if (pistol && !PistolState.isMagazine(magazine)) {
            return null;
        }
        int rounds = pistol ? PistolState.rounds(magazine) : sniper ? SniperState.getRounds(magazine) : GunState.getRounds(magazine);
        int capacity = pistol ? PistolState.CAPACITY : sniper ? SniperMagazineItem.CAPACITY : ((GunMagazineItem) magazine.getItem()).capacity();
        if (rounds < 0 || rounds > capacity) {
            return null;
        }
        List<ItemStack> consumed = new ArrayList<>(Collections.nCopies(inputs.size(), ItemStack.EMPTY));
        consumed.set(magazineIndex, magazine.copyWithCount(1));
        ItemStack result = magazine.copyWithCount(1);
        GunAmmoType rifleType = sniper || pistol ? null : GunState.getAmmoType(magazine);
        ItemStack roundItem = pistol ? ArmoryPistolItems.STAR_PULSE.asStack() : sniper ? new ItemStack(SniperState.getAmmoType(magazine).getRoundItem())
              : rifleType == null ? ItemStack.EMPTY : rifleType.round();
        if (program.equals(UNLOAD)) {
            if (rounds == 0) {
                return null;
            }
            setRounds(result, sniper, 0);
            return new ArmoryIndustryJob(program, 20 + 2 * rounds, consumed, List.of(result, roundItem.copyWithCount(rounds)));
        }
        if (rounds == capacity) {
            return null;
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
            return null;
        }
        if (pistol || sniper) {
            setRounds(result, sniper, rounds + loaded);
        } else {
            GunState.setAmmunition(result, rifleType, rounds + loaded);
        }
        return new ArmoryIndustryJob(program, 20 + 2 * loaded, consumed, List.of(result, ItemStack.EMPTY));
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
