package dev.likeazusa2.mekanismarmory.common.gun;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapLike;
import java.util.LinkedHashMap;
import java.util.Map;

/** Rewrites removed item IDs before the native item registry codec sees them, preserving the component patch. */
public final class GunAmmoSaveMigration {
    private static final String PREFIX = "mekanismarmory:";
    private static final String TYPE = PREFIX + "gun_ammo_type";
    private static final String ROUNDS = PREFIX + "gun_rounds";

    private GunAmmoSaveMigration() { }

    public static <T> DataResult<T> migrate(DynamicOps<T> ops, T input) {
        var stack = ops.getMap(input).result();
        if (stack.isEmpty()) return DataResult.success(input);
        T idValue = stack.get().get("id");
        if (idValue == null) return DataResult.success(input);
        String id = ops.getStringValue(idValue).result().orElse("");
        GunAmmoType legacy = switch (id) {
            case PREFIX + "magazine_armor_piercing" -> GunAmmoType.ARMOR_PIERCING;
            case PREFIX + "magazine_explosive" -> GunAmmoType.EXPLOSIVE;
            default -> null;
        };
        if (legacy == null && !id.equals(PREFIX + "magazine_normal")) return DataResult.success(input);
        T components = stack.get().get("components");
        if (components == null) components = ops.emptyMap();
        var componentMap = ops.getMap(components);
        if (componentMap.error().isPresent()) return DataResult.error(() -> "Invalid rifle magazine component map");
        MapLike<T> map = componentMap.result().orElseThrow();
        int rounds = 0;
        T count = map.get(ROUNDS);
        if (count != null) {
            var decoded = Codec.intRange(0, legacy == GunAmmoType.EXPLOSIVE ? 6 : 30).parse(ops, count);
            if (decoded.error().isPresent()) return DataResult.error(() -> "Invalid rifle magazine rounds: " + decoded.error().orElseThrow().message());
            rounds = decoded.result().orElseThrow();
        }
        GunAmmoType type = legacy == null ? GunAmmoType.NORMAL : legacy;
        T explicitType = map.get(TYPE);
        if (explicitType != null) {
            var decoded = GunAmmoType.CODEC.parse(ops, explicitType);
            if (decoded.error().isPresent()) return DataResult.error(() -> "Invalid rifle ammunition: " + decoded.error().orElseThrow().message());
            GunAmmoType explicit = decoded.result().orElseThrow();
            if (legacy != null && explicit != legacy) return DataResult.error(() -> "Conflicting legacy rifle ammunition");
            type = explicit;
        }
        if (map.get("!" + TYPE) != null && (explicitType != null || rounds > 0)) {
            return DataResult.error(() -> "Conflicting removed rifle ammunition component");
        }
        T migratedComponents = replace(ops, map, TYPE, rounds > 0 ? ops.createString(type.getSerializedName()) : null);
        T migrated = replace(ops, stack.get(), "id", ops.createString(PREFIX + "magazine_normal"));
        return DataResult.success(replace(ops, ops.getMap(migrated).result().orElseThrow(), "components", migratedComponents));
    }

    private static <T> T replace(DynamicOps<T> ops, MapLike<T> input, String key, T value) {
        Map<T, T> output = new LinkedHashMap<>();
        T encodedKey = ops.createString(key);
        input.entries().forEach(entry -> { if (!entry.getFirst().equals(encodedKey)) output.put(entry.getFirst(), entry.getSecond()); });
        if (value != null) output.put(encodedKey, value);
        return ops.createMap(output);
    }
}
