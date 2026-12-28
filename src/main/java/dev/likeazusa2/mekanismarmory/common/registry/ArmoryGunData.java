package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.pack.PackStock;
import com.mojang.serialization.Codec;
import net.minecraft.network.codec.ByteBufCodecs;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import mekanism.common.registration.MekanismDeferredHolder;
import mekanism.common.registration.impl.DataComponentDeferredRegister;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * Native data components of the Meka-Rifle and its ammunition.
 *
 * <p>Three independent persisted values describe a rifle: the firing {@link #GUN_MODE mode}, the integer
 * {@link #GUN_ROUNDS rounds} (bounded by the loaded magazine capacity) and the {@link #GUN_LOADED loaded} contents. The
 * loaded contents are a native {@link ItemContainerContents} with three fixed slots, one per consumable, so each slot keeps
 * its own item and component data without any custom serialization:
 * <ul>
 *     <li>slot {@code 0} ({@link dev.likeazusa2.mekanismarmory.common.gun.GunState#MAGAZINE}) holds a magazine item,</li>
 *     <li>slot {@code 1} ({@link dev.likeazusa2.mekanismarmory.common.gun.GunState#RADIATION_CANISTER}) holds a radiation canister,</li>
 *     <li>slot {@code 2} ({@link dev.likeazusa2.mekanismarmory.common.gun.GunState#ACID_CANISTER}) holds an acid canister.</li>
 * </ul>
 *
 * <p>Every component is both persisted and network synchronized with the native codecs, so native save data and the native
 * network synchronization carry the whole gun state. The deferred register is registered from the mod constructor.
 */
public final class ArmoryGunData {

    /**
     * Deferred register of the gun data components, registered from the mod constructor.
     */
    public static final DataComponentDeferredRegister DATA_COMPONENTS = new DataComponentDeferredRegister(MekanismArmory.MOD_ID);

    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<PackStock>> PACK_STOCK =
          DATA_COMPONENTS.simple("pack_stock", b -> b.persistent(ItemContainerContents.CODEC.comapFlatMap(PackStock::decode, PackStock::items))
                .networkSynchronized(PackStock.STREAM_CODEC).cacheEncoding());
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<Integer>> PACK_DISABLED =
          DATA_COMPONENTS.simple("pack_disabled", b -> b.persistent(Codec.intRange(0, 511)).networkSynchronized(ByteBufCodecs.VAR_INT));
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<Long>> PACK_TARGETS =
          DATA_COMPONENTS.simple("pack_targets", b -> b.persistent(Codec.LONG).networkSynchronized(ByteBufCodecs.VAR_LONG));

    /**
     * Persisted and synchronized firing mode of a rifle. Missing means {@link GunMode#LASER}.
     */
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<GunMode>> GUN_MODE = DATA_COMPONENTS.simple(
          "gun_mode", builder -> builder.persistent(GunMode.CODEC).networkSynchronized(GunMode.STREAM_CODEC));

    /**
     * Persisted and synchronized number of rounds currently loaded in the rifle. Missing means zero.
     */
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<Integer>> GUN_ROUNDS = DATA_COMPONENTS.simple(
          "gun_rounds", builder -> builder.persistent(com.mojang.serialization.Codec.INT)
                .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.VAR_INT));

    /**
     * Persisted and synchronized loaded consumables of a rifle, a native three slot container.
     */
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<ItemContainerContents>> GUN_LOADED = DATA_COMPONENTS.simple(
          "gun_loaded", builder -> builder.persistent(ItemContainerContents.CODEC)
                .networkSynchronized(ItemContainerContents.STREAM_CODEC).cacheEncoding());

    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<GunAmmoType>> GUN_AMMO_TYPE = DATA_COMPONENTS.simple(
          "gun_ammo_type", builder -> builder.persistent(GunAmmoType.CODEC).networkSynchronized(GunAmmoType.STREAM_CODEC));

    private ArmoryGunData() {
    }
}
