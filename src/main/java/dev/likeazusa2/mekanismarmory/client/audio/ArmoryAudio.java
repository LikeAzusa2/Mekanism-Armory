package dev.likeazusa2.mekanismarmory.client.audio;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.EnumMap;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Client preferences stay local even when playing on a dedicated server. */
@Mod(value = MekanismArmory.MOD_ID, dist = Dist.CLIENT)
public final class ArmoryAudio {
    private static final EnumMap<ArmorySoundGroup, ModConfigSpec.IntValue> LEVELS = new EnumMap<>(ArmorySoundGroup.class);
    private static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue LIQUID_GLASS;
    public static final ModConfigSpec.BooleanValue LUNAR_LENSING;
    private static final ModConfigSpec.BooleanValue FLAT_CODEX;
    private static volatile int[] preview;

    static {
        var builder = new ModConfigSpec.Builder();
        builder.comment("Local volume percentages, applied in addition to the Minecraft sound settings.").push("audio");
        for (var group : ArmorySoundGroup.values()) {
            LEVELS.put(group, builder.defineInRange(group.key, 100, 0, 100));
        }
        builder.pop();
        LIQUID_GLASS = builder.comment("Animate the inlays of lunar array segments within 48 blocks.")
              .define("rendering.liquidGlass", true);
        LUNAR_LENSING = builder.comment("Bend the world around an active Lunar Array within 56 blocks.")
              .define("rendering.lunarLensing", true);
        FLAT_CODEX = builder.comment("Use the field terminal without hands or mechanical recoil.")
              .define("rendering.flatFieldCodex", false);
        SPEC = builder.build();
    }

    public ArmoryAudio(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new ArmorySoundScreen(parent));
    }

    public static boolean flatCodex() {
        return SPEC.isLoaded() && FLAT_CODEX.get();
    }

    public static void toggleFlatCodex() {
        if (!SPEC.isLoaded()) return;
        FLAT_CODEX.set(!FLAT_CODEX.get());
        SPEC.save();
    }

    public static float gain(String path) {
        ArmorySoundGroup group = ArmorySoundGroup.route(path.startsWith("preview.") ? path.substring(8) : path);
        int[] draft = preview;
        int master = level(ArmorySoundGroup.MASTER, draft);
        return ArmorySoundGroup.gain(master, group == ArmorySoundGroup.MASTER ? 100 : level(group, draft));
    }

    private static int level(ArmorySoundGroup group, int[] draft) {
        if (draft != null) return draft[group.ordinal()];
        return SPEC.isLoaded() ? LEVELS.get(group).getAsInt() : 100;
    }

    static int[] read() {
        var levels = new int[LEVELS.size()];
        LEVELS.forEach((key, value) -> levels[key.ordinal()] = level(key, null));
        return levels;
    }

    static void preview(int[] levels) {
        preview = levels.clone();
    }

    static void cancelPreview() {
        preview = null;
    }

    static void save(int[] levels) {
        LEVELS.forEach((key, value) -> value.set(levels[key.ordinal()]));
        SPEC.save();
    }
}
