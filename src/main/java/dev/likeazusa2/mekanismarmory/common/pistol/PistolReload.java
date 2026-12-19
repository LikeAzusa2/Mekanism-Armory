package dev.likeazusa2.mekanismarmory.common.pistol;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import dev.likeazusa2.mekanismarmory.common.weapon.MagazineReloadPlan;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

public final class PistolReload {
    public static final int SWAP_TICKS = 16;
    public static final int AUTO = -1;
    private static final MagazineReloadPlan.Magazine STAR = new MagazineReloadPlan.Magazine() {
        @Override public boolean accepts(ItemStack stack) { return PistolState.isMagazine(stack); }
        @Override public boolean typeMatches(ItemStack stack) { return accepts(stack); }
        @Override public int rounds(ItemStack stack) { return PistolState.rounds(stack); }
        @Override public int capacity(ItemStack stack) { return PistolState.CAPACITY; }
        @Override public void fill(ItemStack stack, int rounds) { PistolState.setRounds(stack, rounds); }
    };

    private PistolReload() {
    }

    @Nullable
    public static MagazineReloadPlan quote(Inventory inventory, ItemStack pistol, int slot) {
        ItemStack before = PistolState.magazine(pistol);
        if (!before.isEmpty() && !STAR.accepts(before)) return null;
        if (slot != AUTO) {
            return MagazineReloadPlan.quoteSpare(inventory, pistol, before, STAR, slot, SWAP_TICKS);
        }
        MagazineReloadPlan plan = MagazineReloadPlan.quote(inventory, pistol, before, STAR,
              stack -> stack.is(ArmoryPistolItems.STAR_PULSE), 10, 2, SWAP_TICKS);
        return plan != null && plan.kind() == LoadingKind.SWAP && plan.plannedRounds() <= PistolState.rounds(before) ? null : plan;
    }

    public static String failure(Inventory inventory, ItemStack pistol, int slot) {
        if (slot != AUTO) return "no_spare";
        int rounds = PistolState.rounds(pistol);
        if (rounds == PistolState.CAPACITY) return "full";
        if (!pistol.has(PistolState.LOADED)) {
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                if ((i < 36 || i == Inventory.SLOT_OFFHAND) && PistolState.isMagazine(inventory.getItem(i))) return "no_ammo";
            }
            return "no_magazine";
        }
        return rounds == 0 ? "no_ammo" : "no_spare";
    }
}
