package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import java.util.Locale;
import mekanism.api.annotations.ParametersAreNotNullByDefault;
import mekanism.api.gear.ICustomModule;
import mekanism.api.gear.IModule;
import mekanism.api.gear.ModuleData;
import mekanism.api.gear.config.ModuleConfig;
import mekanism.api.gear.config.ModuleEnumConfig;
import mekanism.api.text.IHasTextComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.StringRepresentable;

/**
 * Antimatter Execution Unit: finishes off a critically wounded target after a primary melee hit made with the Atomic Edge.
 *
 * <p>The installed unit count bounds the selectable absolute execution threshold and the native Module Tweaker selector
 * chooses that threshold, which is the actual threshold. With the default selector the threshold is exactly the historical
 * 20% / 30% tier, so upgraded weapons behave identically.
 *
 * <p>The threshold is kept as an exact integer product of the selected half-percent step and the fixed
 * {@value #THRESHOLD_UNIT_SCALE} scale ({@link #getConfiguredThresholdUnits(int)}), so a selected 5% is exactly
 * {@code 1000 / 20000} rather than a rounded {@code double}. The combat gate compares that integer product directly.
 * The {@code double} threshold and the basis point API remain available for display and existing callers. A zero selected
 * threshold and counts outside {@code 1..}{@link #MAX_STACK_SIZE} produce no effect and no cost.
 *
 * <p>The configured selection is bound immutably when Mekanism constructs the custom instance for a concrete installed
 * module, and native {@code Module} rebuilds that instance whenever a config is replaced, so the next attack observes a
 * tweaker change without a static cache. This class intentionally holds no ticking or event behavior of its own; the native
 * execution strike lives in {@code AntimatterExecutionCombat}.
 */
@ParametersAreNotNullByDefault
public class AntimatterExecutionUnit implements ICustomModule<AntimatterExecutionUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 2;

    /**
     * Native Module Tweaker config selecting the absolute execution threshold of one paid hit.
     */
    public static final ResourceLocation EXECUTION_THRESHOLD = MekanismArmory.id("execution_threshold");

    /**
     * Scale of {@link #getConfiguredThresholdUnits(int)}: the selected half-percent step times one hundred. It is exactly
     * twice the basis point scale, and it is kept because the exact gate is defined in these units and existing callers may
     * still read them.
     */
    public static final int THRESHOLD_UNIT_SCALE = 20_000;

    /**
     * Legacy base execution threshold of one and two installed units at the default full tier, in integer percent of the shared initial
     * maximum health.
     */
    private static final int[] THRESHOLD_PERCENT = {20, 30};

    /**
     * Largest selectable threshold in half-percent steps of one and two installed units: 20% and 30%.
     */
    private static final int[] MAX_THRESHOLD_HALF_PERCENT = {40, 60};

    /**
     * Legacy fraction of the shared initial maximum health below which one and two installed units execute at the default full tier.
     *
     * <p>Only used by the display and numeric API. The combat gate uses the exact integer units instead.
     */
    private static final double[] EXECUTION_THRESHOLD_LEGACY = {0.20D, 0.30D};

    /**
     * Energy consumed per successful execution by one and two installed units at the default full tier.
     */
    private static final long[] ENERGY_COST = {8_000_000L, 16_000_000L};

    private final ExecutionThreshold threshold;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced. A missing threshold config (for example an
     * old save) means the default threshold of the current installed count.
     *
     * @param module installed module whose current configs supply the execution threshold
     */
    public AntimatterExecutionUnit(IModule<AntimatterExecutionUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<ExecutionThreshold> thresholdConfig = module.getConfig(EXECUTION_THRESHOLD);
        this.threshold = clampThreshold(installedCount,
              thresholdConfig == null ? defaultThreshold(installedCount) : thresholdConfig.get());
    }

    /**
     * {@return the execution threshold selection bound to this installed module instance, already clamped to its count}
     */
    public ExecutionThreshold getThresholdSelection() {
        return threshold;
    }

    /**
     * Gets the execution threshold this installed unit uses for the given installed count, using the selected threshold
     * configured on this module instance. The target's current health has to be strictly below
     * {@code initialMaxHealth * threshold} to be executed.
     *
     * <p>This value is meant for display and numeric checks. The combat gate uses
     * {@link #getConfiguredThresholdUnits(int)} instead, because a scaled {@code double} threshold cannot represent every
     * configured limit exactly.
     *
     * @param installedCount number of installed units
     *
     * @return execution threshold as a fraction of the shared initial maximum health
     */
    public double getConfiguredThreshold(int installedCount) {
        return getConfiguredThresholdUnits(installedCount) / (double) THRESHOLD_UNIT_SCALE;
    }

    /**
     * Gets the exact execution threshold this installed unit uses for the given installed count, in units of
     * {@code 1 / }{@value #THRESHOLD_UNIT_SCALE} of the shared initial maximum health.
     *
     * <p>This is the value the combat gate compares against: {@code health * 20000 < initialMaxHealth * units}. Both sides
     * are exact integer products of a {@code float} and a small integer, so a 5% threshold is exactly 1000 units and no
     * epsilon or rounding is involved.
     *
     * @param installedCount number of installed units
     *
     * @return exact threshold units in {@code 0..6000}, or {@code 0} for an invalid count
     */
    public int getConfiguredThresholdUnits(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampThreshold(installedCount, threshold).getHalfPercent() * 100;
    }

    /**
     * Gets the execution threshold in basis points for compatibility with existing display and test callers.
     *
     * <p>The exact gate value is {@link #getConfiguredThresholdUnits(int)}. Every sparse whole-percent choice yields a whole
     * basis point, so this view equals the exact units divided by two without loss; the combat gate still reads the exact
     * units, never this truncating view.
     *
     * @param installedCount number of installed units
     *
     * @return threshold in basis points, or {@code 0} for an invalid count
     */
    public int getConfiguredThresholdBasisPoints(int installedCount) {
        return getConfiguredThresholdUnits(installedCount) / 2;
    }

    /**
     * Gets the energy cost of a successful execution for the given installed count.
     *
     * <p>The price is proportional to the selected threshold:
     * {@code ceil(base * selectedHalfPercent / maximumHalfPercent)}, where {@code base} is the old full-power tier cost.
     * With the default selector the ratio is exactly {@code 1}, so the historical tier cost is preserved.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules, or {@code 0} for an invalid count or a 0% threshold
     */
    public long getConfiguredEnergyCost(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        int selected = clampThreshold(installedCount, threshold).getHalfPercent();
        if (selected <= 0) {
            return 0L;
        }
        long base = ENERGY_COST[installedCount - 1];
        return Math.ceilDiv(base * selected, MAX_THRESHOLD_HALF_PERCENT[installedCount - 1]);
    }

    /**
     * Gets the legacy execution threshold for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return threshold as a fraction of the shared initial maximum health, or {@code 0} if the count is outside
     * {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double threshold(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return EXECUTION_THRESHOLD_LEGACY[installedCount - 1];
    }

    /**
     * Gets the legacy energy cost of a successful execution for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static long energyCost(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        return ENERGY_COST[installedCount - 1];
    }

    /**
     * Gets the legacy exact execution threshold for the given installed unit count, in basis points of the shared initial
     * maximum health.
     *
     * @param installedCount number of installed units
     *
     * @return basis points in the range {@code 0..3000}, or {@code 0} if the count is outside {@code 1..}
     * {@link #MAX_STACK_SIZE}
     */
    public static int thresholdBasisPoints(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return THRESHOLD_PERCENT[installedCount - 1] * 100;
    }

    /**
     * Appends the absolute execution threshold selector to the given native module data builder.
     *
     * @param builder builder of the antimatter execution unit registration
     *
     * @return the same builder
     */
    public static ModuleData.ModuleDataBuilder<AntimatterExecutionUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<AntimatterExecutionUnit> builder) {
        return builder.addInstalledCountConfig(AntimatterExecutionUnit::executionThresholdConfig,
              AntimatterExecutionUnit::executionThresholdConfigCodec,
              AntimatterExecutionUnit::executionThresholdConfigStreamCodec);
    }

    /**
     * {@return the default execution threshold config of an installed count, bounded to that count's selectable values}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<ExecutionThreshold> executionThresholdConfig(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.createBounded(EXECUTION_THRESHOLD, defaultThreshold(count),
              selectableThresholdCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #executionThresholdConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<ExecutionThreshold>> executionThresholdConfigCodec(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.codec(ExecutionThreshold.CODEC, ExecutionThreshold.class, selectableThresholdCount(count));
    }

    /**
     * {@return the guarded network codec of {@link #executionThresholdConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<ExecutionThreshold>> executionThresholdConfigStreamCodec(int installedCount) {
        int count = validCount(installedCount);
        return boundedStreamCodec(ExecutionThreshold.values(), ExecutionThreshold.class, selectableThresholdCount(count));
    }

    /**
     * {@return the largest selectable threshold in half-percent steps of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static int maxThresholdHalfPercent(int installedCount) {
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0 : MAX_THRESHOLD_HALF_PERCENT[installedCount - 1];
    }

    /**
     * {@return the default threshold of an installed count, which is its largest selectable value}.
     *
     * @param installedCount number of installed units
     */
    public static ExecutionThreshold defaultThreshold(int installedCount) {
        return ExecutionThreshold.byHalfPercent(maxThresholdHalfPercent(installedCount));
    }

    /**
     * {@return the number of threshold values an installed count may select}.
     *
     * @param installedCount number of installed units
     */
    public static int selectableThresholdCount(int installedCount) {
        int maximum = maxThresholdHalfPercent(installedCount);
        int count = 0;
        for (ExecutionThreshold value : ExecutionThreshold.values()) {
            if (value.getHalfPercent() <= maximum) {
                count++;
            }
        }
        return Math.max(1, count);
    }

    /**
     * Clamps a threshold selection to the values the given installed count may select. An over-max selection (for example
     * after removing units) falls back to the count's default, which is its largest value.
     *
     * @param installedCount number of installed units
     * @param selected       selected threshold
     *
     * @return clamped threshold, or {@link ExecutionThreshold#H0} for an invalid count
     */
    public static ExecutionThreshold clampThreshold(int installedCount, ExecutionThreshold selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return ExecutionThreshold.H0;
        }
        int maximum = maxThresholdHalfPercent(installedCount);
        return selected == null || selected.getHalfPercent() > maximum ? defaultThreshold(installedCount) : selected;
    }

    private static int validCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * {@return a network codec that rejects an ordinal outside the bounds of the installed count instead of silently clamping}.
     */
    private static <T extends Enum<T> & IHasTextComponent> StreamCodec<ByteBuf, ModuleEnumConfig<T>> boundedStreamCodec(
          T[] values, Class<T> enumClass, int selectableCount) {
        StreamCodec<ByteBuf, T> enumCodec = ByteBufCodecs.VAR_INT.map(ordinal -> {
            if (ordinal < 0 || ordinal >= values.length) {
                throw new DecoderException("Invalid " + enumClass.getSimpleName() + " ordinal " + ordinal);
            }
            return values[ordinal];
        }, value -> value.ordinal());
        StreamCodec<ByteBuf, ModuleEnumConfig<T>> base = ModuleEnumConfig.streamCodec(enumCodec, enumClass, selectableCount);
        return StreamCodec.of((buffer, config) -> base.encode(buffer, config), buffer -> {
            ModuleEnumConfig<T> config = base.decode(buffer);
            if (config.get().ordinal() >= selectableCount) {
                throw new DecoderException("Selected " + enumClass.getSimpleName() + " " + config.get()
                      + " exceeds the " + selectableCount + " selectable values of this installed count");
            }
            return config;
        });
    }

    /**
     * Absolute execution threshold choices at the default full tier. The installed count bounds how many choices are visible;
     * the sparse five-percent stops keep every tier's old maximum (20% / 30%) as the largest selectable value.
     */
    public enum ExecutionThreshold implements IHasTextComponent, StringRepresentable {
        H0(0, "0"),
        H5(10, "5"),
        H10(20, "10"),
        H15(30, "15"),
        H20(40, "20"),
        H25(50, "25"),
        H30(60, "30");

        public static final ExecutionThreshold[] VALUES = values();
        public static final Codec<ExecutionThreshold> CODEC = StringRepresentable.fromEnum(ExecutionThreshold::values);

        private final String serializedName;
        private final int halfPercent;
        private final Component label;

        ExecutionThreshold(int halfPercent, String label) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.halfPercent = halfPercent;
            this.label = Component.literal(label);
        }

        /**
         * {@return the threshold in half-percent steps, so 2.5% is {@code 5}}
         */
        public int getHalfPercent() {
            return halfPercent;
        }

        /**
         * {@return the threshold percentage, for example {@code 2.5}}
         */
        public double getPercent() {
            return halfPercent / 2.0D;
        }

        /**
         * {@return the threshold in basis points at the default full tier, for example {@code 500} for 5%}
         */
        public int getBasisPoints() {
            return halfPercent * 50;
        }

        public static ExecutionThreshold byHalfPercent(int halfPercent) {
            for (ExecutionThreshold value : VALUES) {
                if (value.halfPercent == halfPercent) {
                    return value;
                }
            }
            return H0;
        }

        @Override
        public Component getTextComponent() {
            return label;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }
    }
}
