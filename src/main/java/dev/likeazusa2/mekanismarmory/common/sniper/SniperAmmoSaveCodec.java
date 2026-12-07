package dev.likeazusa2.mekanismarmory.common.sniper;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoSaveMigration;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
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
                input = migrated.result().orElseThrow();
                var map = ops.getMap(input).result().map(stack -> stack.get("components"))
                      .flatMap(components -> ops.getMap(components).result());
                if (map.isPresent()) {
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
