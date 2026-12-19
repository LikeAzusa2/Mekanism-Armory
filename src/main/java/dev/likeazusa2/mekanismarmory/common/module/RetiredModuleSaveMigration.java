package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Dynamic;
import com.mojang.serialization.DynamicOps;
import java.util.List;

/** Removes only the retired installed unit before Mekanism resolves its registry id. */
public final class RetiredModuleSaveMigration {
    private static final String RETIRED_UNIT = "mekanismarmory:resonant_feed_unit";

    private RetiredModuleSaveMigration() {
    }

    public static <T> T migrate(DynamicOps<T> ops, T input) {
        Dynamic<T> stack = new Dynamic<>(ops, input);
        var components = stack.get("components").result();
        if (components.isEmpty()) {
            return input;
        }
        var container = components.get().get("mekanism:module_container").result();
        if (container.isEmpty()) {
            return input;
        }
        var modules = container.get().get("modules").asStreamOpt().result();
        if (modules.isEmpty()) {
            return input;
        }
        List<Dynamic<T>> original = modules.get().toList();
        List<Dynamic<T>> remaining = original.stream()
              .filter(module -> !RETIRED_UNIT.equals(module.get("type").asString(""))).toList();
        if (remaining.size() == original.size()) {
            return input;
        }
        Dynamic<T> migrated = container.get().set("modules", stack.createList(remaining.stream()));
        return stack.set("components", components.get().set("mekanism:module_container", migrated)).getValue();
    }
}
