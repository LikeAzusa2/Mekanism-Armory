package dev.likeazusa2.mekanismarmory.common.transmitter;

import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryItems;
import java.util.Locale;
import java.util.function.Supplier;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.common.ModConfigSpec;

public enum PipelineTier {
    RADIANT(Rank.RADIANT, () -> ArmoryItems.ALLOY_RADIANT.value(), 65_536_000L, 256_000, 2_048_000L, 60, 8, 1_000_000),
    RESONANT(Rank.RESONANT, () -> ArmoryItems.ALLOY_RESONANT.value(), 524_288_000L, 512_000, 4_096_000L, 70, 6, 10_000_000),
    PHASE(Rank.PHASE, () -> ArmoryItems.ALLOY_PHASE.value(), 4_194_304_000L, 1_024_000, 8_192_000L, 80, 4, 100_000_000),
    SINGULARITY(Rank.SINGULARITY, () -> ArmoryItems.ALLOY_SINGULARITY.value(), 33_554_432_000L, 2_048_000, 16_384_000L, 90, 2, 1_000_000_000);

    public final String id = name().toLowerCase(Locale.ROOT);
    public final int color;
    public final Supplier<Item> alloy;
    public final ModConfigSpec.LongValue energy, chemical, chemicalPull;
    public final ModConfigSpec.IntValue fluid, fluidPull, speed, interval, insulation;
    static final ModConfigSpec SPEC = Config.BUILDER.build();

    private static final class Config {
        static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    }

    PipelineTier(Rank rank, Supplier<Item> alloy, long joules, int liquid, long gas, int movement, int ticks, int resistance) {
        this.color = rank.color;
        this.alloy = alloy;
        var config = Config.BUILDER.push(id);
        energy = config.comment("Cable capacity per segment in J").worldRestart().defineInRange("energy", joules, 1, 1_000_000_000_000L);
        fluid = config.comment("Mechanical pipe capacity per segment in mB").worldRestart().defineInRange("fluid", liquid, 1, Integer.MAX_VALUE);
        fluidPull = config.comment("Mechanical pipe pull per face in mB/t").defineInRange("fluidPull", liquid / 4, 1, Integer.MAX_VALUE);
        chemical = config.comment("Tube capacity per segment in mB").worldRestart().defineInRange("chemical", gas, 1, 1_000_000_000_000L);
        chemicalPull = config.comment("Tube pull per face in mB/t").defineInRange("chemicalPull", gas / 4, 1, 1_000_000_000_000L);
        speed = config.comment("Transport progress per tick, 100 per block").worldRestart().defineInRange("speed", movement, 1, 100);
        interval = config.comment("Ticks between successful pulls").defineInRange("interval", ticks, 1, 200);
        insulation = config.comment("Inverse heat conduction to the environment").defineInRange("insulation", resistance, 1, Integer.MAX_VALUE);
        config.pop();
    }
}
