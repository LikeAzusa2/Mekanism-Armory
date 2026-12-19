package dev.likeazusa2.mekanismarmory.common.pistol;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.item.PistolMagazineItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunData;
import java.util.List;
import mekanism.common.registration.MekanismDeferredHolder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/** A single physical star magazine owns the count, even when installed. */
public final class PistolState {
    public static final int CAPACITY = 12;
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<Integer>> ROUNDS =
          ArmoryGunData.DATA_COMPONENTS.simple("pistol_rounds", b -> b.persistent(Codec.intRange(0, CAPACITY))
                .networkSynchronized(ByteBufCodecs.VAR_INT.map(PistolState::checked, PistolState::checked)));
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<ItemContainerContents>> LOADED =
          ArmoryGunData.DATA_COMPONENTS.simple("pistol_loaded", b -> b.persistent(ItemContainerContents.CODEC.validate(PistolState::validate))
                .networkSynchronized(ItemContainerContents.STREAM_CODEC.map(PistolState::checked, PistolState::checked)).cacheEncoding());

    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<Long>> READY_UNTIL =
          ArmoryGunData.DATA_COMPONENTS.simple("pistol_ready_until", b -> b.persistent(Codec.LONG.validate(tick -> tick < 0
                      ? DataResult.error(() -> "Negative SP01 recovery tick") : DataResult.success(tick)))
                .networkSynchronized(ByteBufCodecs.VAR_LONG.map(PistolState::ready, PistolState::ready)));

    private PistolState() {
    }

    public static void register() {
    }

    private static long ready(long tick) {
        if (tick < 0) throw new IllegalArgumentException("Negative SP01 recovery tick");
        return tick;
    }

    private static int checked(int count) {
        if (count < 0 || count > CAPACITY) {
            throw new IllegalArgumentException("Invalid SP01 count: " + count);
        }
        return count;
    }

    private static DataResult<ItemContainerContents> validate(ItemContainerContents value) {
        if (value.getSlots() != 1 || !isMagazine(value.getStackInSlot(0))) {
            return DataResult.error(() -> "SP01 takes one star magazine");
        }
        return DataResult.success(value);
    }

    private static ItemContainerContents checked(ItemContainerContents value) {
        return validate(value).getOrThrow();
    }

    public static boolean isMagazine(ItemStack stack) {
        if (!(stack.getItem() instanceof PistolMagazineItem) || stack.getCount() != 1 || stack.has(LOADED)) {
            return false;
        }
        int count = stack.getOrDefault(ROUNDS, 0);
        return count >= 0 && count <= CAPACITY;
    }

    public static ItemStack magazine(ItemStack pistol) {
        return pistol.getOrDefault(LOADED, ItemContainerContents.EMPTY).copyOne();
    }

    public static void install(ItemStack pistol, ItemStack magazine) {
        if (!(pistol.getItem() instanceof MekaPistolItem) || !magazine.isEmpty() && !isMagazine(magazine)) {
            throw new IllegalArgumentException("Invalid star magazine or container");
        }
        if (magazine.isEmpty()) {
            pistol.remove(LOADED);
        } else {
            pistol.set(LOADED, ItemContainerContents.fromItems(List.of(magazine)));
        }
    }

    public static int rounds(ItemStack stack) {
        if (stack.getItem() instanceof MekaPistolItem) {
            var contents = stack.getOrDefault(LOADED, ItemContainerContents.EMPTY);
            return contents.getSlots() == 0 ? 0 : contents.getStackInSlot(0).getOrDefault(ROUNDS, 0);
        }
        return stack.getOrDefault(ROUNDS, 0);
    }

    public static void setRounds(ItemStack magazine, int count) {
        if (!isMagazine(magazine)) {
            throw new IllegalArgumentException("Not a star magazine");
        }
        if (count == 0) {
            magazine.remove(ROUNDS);
        } else {
            magazine.set(ROUNDS, checked(count));
        }
    }

    public static int litBars(int rounds) {
        return (rounds + 2) / 3;
    }
}
