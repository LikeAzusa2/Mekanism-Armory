package dev.likeazusa2.mekanismarmory.common.omega;

import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class OmegaConfig {
    private static final int DEFAULT_ISOLATION = 80;
    private static final ModConfigSpec.IntValue MAX_ISOLATION;
    private static final ModConfigSpec SPEC;

    static {
        var builder = new ModConfigSpec.Builder();
        MAX_ISOLATION = builder.comment("Damage isolated at the highest Phase Isolation setting with three units installed (%).",
              "相位隔绝单元安装三个时的最高伤害隔绝比例（%），不影响生命上限守护。")
              .defineInRange("maxPhaseIsolationPercent", DEFAULT_ISOLATION, DEFAULT_ISOLATION, 100);
        SPEC = builder.build();
    }

    private OmegaConfig() {
    }

    public static void register(ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, SPEC, "mekanismarmory-omega.toml");
    }

    public static int maxPhaseIsolationPercent() {
        return SPEC.isLoaded() ? MAX_ISOLATION.getAsInt() : DEFAULT_ISOLATION;
    }
}
