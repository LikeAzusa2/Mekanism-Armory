package dev.likeazusa2.mekanismarmory.common.sniper;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoSaveMigration;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.module.RetiredModuleSaveMigration;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/** Rejects invalid ammunition before native optional fields can manufacture a partial whole stack. */
public final class SniperAmmoSaveCodec {
    private SniperAmmoSaveCodec() {
    }

    public static Codec<ItemStack> strict(Codec<ItemStack> nativeCodec) {
        return new Codec<>() {
            @Override
            public <T> DataResult<Pair<ItemStack, T>> decode(DynamicOps<T> ops, T input) {
                var migrated = GunAmmoSaveMigration.migrate(ops, input);
                if (migrated.error().isPresent()) return DataResult.error(() -> migrated.error().orElseThrow().message());
                input = RetiredModuleSaveMigration.migrate(ops, migrated.result().orElseThrow());
                var map = ops.getMap(input).result().map(stack -> stack.get("components"))
                      .flatMap(components -> ops.getMap(components).result());
                if (map.isPresent()) {
                    String itemId = ops.getMap(input).result().map(stack -> stack.get("id"))
                          .flatMap(id -> ops.getStringValue(id).result()).orElse("");
                    if (itemId.equals("mekanismarmory:magazine_high_capacity")) {
                        T count = map.get().get("mekanismarmory:gun_rounds");
                        var rounds = count == null ? DataResult.success(0)
                              : Codec.intRange(0, dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem.HIGH_CAPACITY).parse(ops, count);
                        if (rounds.error().isPresent()) return DataResult.error(() -> "Invalid HC rifle magazine rounds");
                        T ammo = map.get().get("mekanismarmory:gun_ammo_type");
                        if (rounds.result().orElseThrow() > 0 && ammo == null) {
                            return DataResult.error(() -> "Loaded HC rifle magazine requires ammunition identity");
                        }
                        if (map.get().get("!mekanismarmory:gun_ammo_type") != null
                              && (ammo != null || rounds.result().orElseThrow() > 0)) {
                            return DataResult.error(() -> "Conflicting removed HC rifle ammunition component");
                        }
                    }
                    for (String key : new String[]{"mekanismarmory:sniper_ammo_type", "mekanismarmory:sniper_ammo_preference"}) {
                        T value = map.get().get(key);
                        if (value != null) {
                            var decoded = SniperAmmoType.CODEC.parse(ops, value);
                            if (decoded.error().isPresent()) {
                                return DataResult.error(() -> "Invalid " + key + ": " + decoded.error().orElseThrow().message());
                            }
                        }
                    }
                    T rifleType = map.get().get("mekanismarmory:gun_ammo_type");
                    if (rifleType != null && GunAmmoType.CODEC.parse(ops, rifleType).error().isPresent()) {
                        return DataResult.error(() -> "Invalid gun_ammo_type");
                    }
                    for (String containerKey : new String[]{"mekanismarmory:sniper_loaded", "mekanismarmory:gun_loaded"}) {
                        T loaded = map.get().get(containerKey);
                        if (loaded != null) {
                            // Reject at the enclosing stack too: native list/map codecs may retain partial slots,
                            // and the optional components field can turn any component error into an empty patch.
                            var decoded = ItemContainerContents.CODEC.parse(ops, loaded);
                            if (decoded.error().isPresent()) {
                                return DataResult.error(() -> "Invalid " + containerKey + ": " + decoded.error().orElseThrow().message());
                            }
                        }
                    }
                }
                return nativeCodec.decode(ops, input);
            }

            @Override
            public <T> DataResult<T> encode(ItemStack value, DynamicOps<T> ops, T prefix) {
                return nativeCodec.encode(value, ops, prefix);
            }
        };
    }
}
