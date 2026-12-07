package dev.likeazusa2.mekanismarmory.common.registry;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import java.util.UUID;
import mekanism.common.registration.MekanismDeferredHolder;
import mekanism.common.registration.impl.DataComponentDeferredRegister;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/** Native persisted/synchronized sniper state, separate from every existing rifle component. */
public final class ArmorySniperData {
    public static final DataComponentDeferredRegister DATA_COMPONENTS = ArmoryGunData.DATA_COMPONENTS;
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<SniperAmmoType>> SNIPER_AMMO_TYPE =
          DATA_COMPONENTS.simple("sniper_ammo_type", b -> b.persistent(SniperAmmoType.CODEC)
                .networkSynchronized(SniperAmmoType.STREAM_CODEC));
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<SniperAmmoType>> SNIPER_AMMO_PREFERENCE =
          DATA_COMPONENTS.simple("sniper_ammo_preference", b -> b.persistent(SniperAmmoType.CODEC)
                .networkSynchronized(SniperAmmoType.STREAM_CODEC));
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<Integer>> SNIPER_ROUNDS =
          DATA_COMPONENTS.simple("sniper_rounds", b -> b.persistent(Codec.intRange(0, SniperMagazineItem.CAPACITY))
                .networkSynchronized(ByteBufCodecs.VAR_INT.map(ArmorySniperData::rounds, ArmorySniperData::rounds)));
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<ItemContainerContents>> SNIPER_LOADED =
          DATA_COMPONENTS.simple("sniper_loaded", b -> b.persistent(ItemContainerContents.CODEC.validate(ArmorySniperData::contents))
                .networkSynchronized(ItemContainerContents.STREAM_CODEC.map(ArmorySniperData::checkedContents,
                      ArmorySniperData::checkedContents)).cacheEncoding());
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<UUID>> SNIPER_WEAPON_ID =
          DATA_COMPONENTS.simple("sniper_weapon_id", b -> b.persistent(UUIDUtil.CODEC).networkSynchronized(UUIDUtil.STREAM_CODEC));
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<Long>> SNIPER_READY_UNTIL =
          DATA_COMPONENTS.simple("sniper_ready_until", b -> b.persistent(Codec.LONG.validate(v -> v >= 0
                      ? DataResult.success(v) : DataResult.error(() -> "Negative sniper recovery timestamp")))
                .networkSynchronized(ByteBufCodecs.VAR_LONG.map(ArmorySniperData::ready, ArmorySniperData::ready)));

    private ArmorySniperData() {
    }

    private static int rounds(int value) {
        if (value < 0 || value > SniperMagazineItem.CAPACITY) {
            throw new IllegalArgumentException("Sniper rounds outside 0..5: " + value);
        }
        return value;
    }

    private static long ready(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("Negative sniper recovery timestamp");
        }
        return value;
    }

    private static DataResult<ItemContainerContents> contents(ItemContainerContents value) {
        if (value.getSlots() > 1) {
            return DataResult.error(() -> "Sniper accepts exactly one magazine slot");
        }
        if (value.getSlots() == 1) {
            ItemStack magazine = value.getStackInSlot(0);
            if (!magazine.isEmpty() && (!(magazine.getItem() instanceof SniperMagazineItem) || magazine.getCount() != 1)) {
                return DataResult.error(() -> "Invalid sniper magazine contents");
            }
        }
        return DataResult.success(value);
    }

    private static ItemContainerContents checkedContents(ItemContainerContents value) {
        return contents(value).getOrThrow();
    }

    public static void register() {
        // Force declarations before the shared native component register is attached.
    }
}
