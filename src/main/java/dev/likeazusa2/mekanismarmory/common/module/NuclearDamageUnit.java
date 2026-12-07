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
 * Nuclear Damage Unit: suppresses healing, shaves a fraction of the initial maximum health and adds Mekanism radiation to a
 * target struck by the Atomic Edge.
 *
 * <p>The installed unit count bounds every selectable absolute value and the native Module Tweaker selectors choose those
 * absolute values, which are the actual effects. With the default selectors the configured numbers are exactly the
 * historical tier values, so an upgraded weapon behaves identically to an old one.
 *
 * <p>The combat pipeline consumes {@link #getConfiguredHealSuppression(int)},
 * {@link #getConfiguredMaxHealthDrain(int)}, {@link #getConfiguredMaxHealthCap(int)},
 * {@link #getConfiguredRadiationDose(int)} and {@link #getConfiguredEnergyCost(int)}; the installed unit count sets the
 * bounds while the native module tweaker config selects the requested values. The configured selections are bound
 * immutably when Mekanism constructs the custom instance for a concrete installed module, and native {@code Module}
 * rebuilds that instance whenever a config is replaced, so the next attack observes a tweaker change without a static
 * cache.
 *
 * <p>The temporary attribute modifier and the 200 tick window live in {@code NuclearDamageCombat}; the radiation dosage
 * itself is owned by Mekanism's native {@code IRadiationManager} (native decay, save lifetime, shielding and enable checks
 * included). This class intentionally holds no ticking, attribute or event behavior of its own.
 */
@ParametersAreNotNullByDefault
public class NuclearDamageUnit implements ICustomModule<NuclearDamageUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 3;

    /**
     * Native Module Tweaker config selecting the absolute heal suppression of one paid hit.
     */
    public static final ResourceLocation HEAL_SUPPRESSION = MekanismArmory.id("heal_suppression");

    /**
     * Native Module Tweaker config selecting the absolute per-hit maximum health drain.
     */
    public static final ResourceLocation MAX_HEALTH_DRAIN = MekanismArmory.id("max_health_drain");

    /**
     * Native Module Tweaker config selecting the absolute accumulated drain cap of one window.
     */
    public static final ResourceLocation MAX_HEALTH_CAP = MekanismArmory.id("max_health_cap");

    /**
     * Native Module Tweaker config selecting the absolute radiation dose of one paid hit.
     */
    public static final ResourceLocation RADIATION_DOSE = MekanismArmory.id("radiation_dose");

    /**
     * Fixed lifetime of one infection window in ticks, measured from the most recent paid hit. A new hit refreshes the window
     * instead of extending it.
     */
    public static final int DURATION_TICKS = 200;

    /**
     * Fraction of every positive heal that is removed by 1, 2 and 3 installed units at the default full tier and the default selectors.
     */
    private static final double[] HEAL_SUPPRESSION_LEGACY = {0.50D, 0.75D, 1.00D};

    /**
     * Fraction of the shared initial maximum health that one paid hit shaves off for 1, 2 and 3 installed units at the default full tier and
     * the default selectors.
     */
    private static final double[] MAX_HEALTH_DRAIN_LEGACY = {0.03D, 0.06D, 0.10D};

    /**
     * Fraction of the shared initial maximum health that the accumulated drain of one window may never exceed for 1, 2 and 3
     * installed units at the default full tier and the default selectors.
     */
    private static final double[] MAX_HEALTH_CAP_LEGACY = {0.20D, 0.35D, 0.50D};

    /**
     * Radiation dose in Sv added to the target by one paid hit for 1, 2 and 3 installed units at the default full tier and the default
     * selectors.
     */
    private static final double[] RADIATION_DOSE_LEGACY = {0.01D, 0.02D, 0.04D};

    /**
     * Energy consumed per successful hit by 1, 2 and 3 installed units at the default full tier and the default selectors.
     */
    private static final long[] ENERGY_COST = {200_000L, 400_000L, 800_000L};

    /**
     * Largest selectable heal suppression percentage of 1, 2 and 3 installed units.
     */
    private static final int[] MAX_HEAL_SUPPRESSION_PERCENT = {50, 75, 100};

    /**
     * Largest selectable drain in milli-percent of 1, 2 and 3 installed units: 3%, 6% and 10%.
     */
    private static final int[] MAX_DRAIN_MILLI_PERCENT = {3_000, 6_000, 10_000};

    /**
     * Largest selectable accumulated cap percentage of 1, 2 and 3 installed units.
     */
    private static final int[] MAX_CAP_PERCENT = {20, 35, 50};

    /**
     * Largest selectable dose in micro-sieverts of 1, 2 and 3 installed units: 10, 20 and 40 mSv.
     */
    private static final int[] MAX_DOSE_MICRO_SIEVERTS = {10_000, 20_000, 40_000};

    private final HealSuppression healSuppression;
    private final MaxHealthDrain maxHealthDrain;
    private final MaxHealthCap maxHealthCap;
    private final RadiationDose radiationDose;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced, which keeps the bound selections in sync
     * with the native module tweaker without a shared static cache. A missing config (for example an old save or a module
     * registered before the tuning configs were appended) means the default of the current installed count.
     *
     * @param module installed module whose current configs supply the absolute selectors
     */
    public NuclearDamageUnit(IModule<NuclearDamageUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<HealSuppression> healConfig = module.getConfig(HEAL_SUPPRESSION);
        this.healSuppression = clampHealSuppression(installedCount,
              healConfig == null ? defaultHealSuppression(installedCount) : healConfig.get());
        ModuleConfig<MaxHealthDrain> drainConfig = module.getConfig(MAX_HEALTH_DRAIN);
        this.maxHealthDrain = clampMaxHealthDrain(installedCount,
              drainConfig == null ? defaultMaxHealthDrain(installedCount) : drainConfig.get());
        ModuleConfig<MaxHealthCap> capConfig = module.getConfig(MAX_HEALTH_CAP);
        this.maxHealthCap = clampMaxHealthCap(installedCount,
              capConfig == null ? defaultMaxHealthCap(installedCount) : capConfig.get());
        ModuleConfig<RadiationDose> doseConfig = module.getConfig(RADIATION_DOSE);
        this.radiationDose = clampRadiationDose(installedCount,
              doseConfig == null ? defaultRadiationDose(installedCount) : doseConfig.get());
    }

    /**
     * {@return the heal suppression selection bound to this installed module instance, already clamped to its count}
     */
    public HealSuppression getHealSuppressionSelection() {
        return healSuppression;
    }

    /**
     * {@return the maximum health drain selection bound to this installed module instance, already clamped to its count}
     */
    public MaxHealthDrain getMaxHealthDrainSelection() {
        return maxHealthDrain;
    }

    /**
     * {@return the maximum health cap selection bound to this installed module instance, already clamped to its count}
     */
    public MaxHealthCap getMaxHealthCapSelection() {
        return maxHealthCap;
    }

    /**
     * {@return the radiation dose selection bound to this installed module instance, already clamped to its count}
     */
    public RadiationDose getRadiationDoseSelection() {
        return radiationDose;
    }

    /**
     * Gets the heal suppression this installed unit applies for the given installed count, using the selected absolute value
     * configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return suppressed fraction of every positive heal, between {@code 0} and {@code 1}
     */
    public double getConfiguredHealSuppression(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return clampHealSuppression(installedCount, healSuppression).getPercent() / 100.0D;
    }

    /**
     * Gets the per-hit maximum health drain this installed unit applies for the given installed count, using the selected
     * absolute value configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return drained fraction of the shared initial maximum health
     */
    public double getConfiguredMaxHealthDrain(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return clampMaxHealthDrain(installedCount, maxHealthDrain).getPercent() / 100.0D;
    }

    /**
     * Gets the accumulated drain cap this installed unit applies for the given installed count, using the selected absolute
     * value configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return cap as a fraction of the shared initial maximum health
     */
    public double getConfiguredMaxHealthCap(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return clampMaxHealthCap(installedCount, maxHealthCap).getPercent() / 100.0D;
    }

    /**
     * Gets the radiation dose one paid hit adds for the given installed count, using the selected absolute value configured
     * on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return radiation dose in Sv
     */
    public double getConfiguredRadiationDose(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return clampRadiationDose(installedCount, radiationDose).getMicroSieverts() / 1_000_000.0D;
    }

    /**
     * Gets the energy cost of a successful hit for the given installed count.
     *
     * <p>The price is one shared payment for all independently selectable sub-effects:
     * {@code ceil(base * max(suppressionRatio, effectiveDrainRatio, doseRatio))}, where {@code base} is the old full-power
     * tier cost and every ratio is the selected absolute value divided by the largest value the installed count may select.
     * A drain only counts when both its amount and its cap are positive, so a cap alone never creates a paid effect. With
     * the default selectors every ratio is {@code 1} and the cost is exactly the historical tier cost.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules, or {@code 0} when no sub-effect is active
     */
    public long getConfiguredEnergyCost(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        long base = ENERGY_COST[installedCount - 1];
        long cost = 0L;
        HealSuppression suppression = clampHealSuppression(installedCount, healSuppression);
        if (suppression.getPercent() > 0) {
            cost = Math.max(cost, proportionalCost(base, suppression.getPercent(),
                  MAX_HEAL_SUPPRESSION_PERCENT[installedCount - 1]));
        }
        MaxHealthDrain drain = clampMaxHealthDrain(installedCount, maxHealthDrain);
        MaxHealthCap cap = clampMaxHealthCap(installedCount, maxHealthCap);
        if (drain.getMilliPercent() > 0 && cap.getPercent() > 0) {
            cost = Math.max(cost, proportionalCost(base, drain.getMilliPercent(),
                  MAX_DRAIN_MILLI_PERCENT[installedCount - 1]));
        }
        RadiationDose dose = clampRadiationDose(installedCount, radiationDose);
        if (dose.getMicroSieverts() > 0) {
            cost = Math.max(cost, proportionalCost(base, dose.getMicroSieverts(),
                  MAX_DOSE_MICRO_SIEVERTS[installedCount - 1]));
        }
        return cost;
    }

    /**
     * {@return the exact integer ceiling of {@code base * selected / maximum}}.
     */
    private static long proportionalCost(long base, long selected, long maximum) {
        return Math.ceilDiv(base * selected, maximum);
    }

    /**
     * Gets the legacy heal suppression for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return suppressed fraction of every positive heal, or {@code 0} if the count is outside
     * {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double healSuppression(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return HEAL_SUPPRESSION_LEGACY[installedCount - 1];
    }

    /**
     * Gets the legacy per-hit maximum health drain for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return drained fraction of the initial maximum health, or {@code 0} if the count is outside
     * {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double maxHealthDrain(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return MAX_HEALTH_DRAIN_LEGACY[installedCount - 1];
    }

    /**
     * Gets the legacy accumulated drain cap for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return cap as a fraction of the initial maximum health, or {@code 0} if the count is outside
     * {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double maxHealthCap(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return MAX_HEALTH_CAP_LEGACY[installedCount - 1];
    }

    /**
     * Gets the legacy radiation dose one paid hit adds for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return radiation dose in Sv, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double radiationDose(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return RADIATION_DOSE_LEGACY[installedCount - 1];
    }

    /**
     * Gets the legacy energy cost of a successful hit for the given installed unit count at the default full tier.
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

    // -------------------------------------------------------------------------------------------------------------
    // Native module tweaker registration. Main appends these after the existing enabled config.
    // -------------------------------------------------------------------------------------------------------------

    /**
     * Appends the four absolute tuning selectors to the given native module data builder.
     *
     * @param builder builder of the nuclear damage unit registration
     *
     * @return the same builder
     */
    public static ModuleData.ModuleDataBuilder<NuclearDamageUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<NuclearDamageUnit> builder) {
        return builder
              .addInstalledCountConfig(NuclearDamageUnit::healSuppressionConfig,
                    NuclearDamageUnit::healSuppressionConfigCodec,
                    NuclearDamageUnit::healSuppressionConfigStreamCodec)
              .addInstalledCountConfig(NuclearDamageUnit::maxHealthDrainConfig,
                    NuclearDamageUnit::maxHealthDrainConfigCodec,
                    NuclearDamageUnit::maxHealthDrainConfigStreamCodec)
              .addInstalledCountConfig(NuclearDamageUnit::maxHealthCapConfig,
                    NuclearDamageUnit::maxHealthCapConfigCodec,
                    NuclearDamageUnit::maxHealthCapConfigStreamCodec)
              .addInstalledCountConfig(NuclearDamageUnit::radiationDoseConfig,
                    NuclearDamageUnit::radiationDoseConfigCodec,
                    NuclearDamageUnit::radiationDoseConfigStreamCodec);
    }

    /**
     * {@return the default heal suppression config of an installed count, bounded to that count's selectable values}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<HealSuppression> healSuppressionConfig(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.createBounded(HEAL_SUPPRESSION, defaultHealSuppression(count),
              selectableHealSuppressionCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #healSuppressionConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<HealSuppression>> healSuppressionConfigCodec(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.codec(HealSuppression.CODEC, HealSuppression.class, selectableHealSuppressionCount(count));
    }

    /**
     * {@return the guarded network codec of {@link #healSuppressionConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<HealSuppression>> healSuppressionConfigStreamCodec(int installedCount) {
        int count = validCount(installedCount);
        return boundedStreamCodec(HealSuppression.values(), HealSuppression.class, selectableHealSuppressionCount(count));
    }

    /**
     * {@return the default drain config of an installed count, bounded to that count's selectable values}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<MaxHealthDrain> maxHealthDrainConfig(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.createBounded(MAX_HEALTH_DRAIN, defaultMaxHealthDrain(count),
              selectableMaxHealthDrainCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #maxHealthDrainConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<MaxHealthDrain>> maxHealthDrainConfigCodec(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.codec(MaxHealthDrain.CODEC, MaxHealthDrain.class, selectableMaxHealthDrainCount(count));
    }

    /**
     * {@return the guarded network codec of {@link #maxHealthDrainConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<MaxHealthDrain>> maxHealthDrainConfigStreamCodec(int installedCount) {
        int count = validCount(installedCount);
        return boundedStreamCodec(MaxHealthDrain.values(), MaxHealthDrain.class, selectableMaxHealthDrainCount(count));
    }

    /**
     * {@return the default cap config of an installed count, bounded to that count's selectable values}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<MaxHealthCap> maxHealthCapConfig(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.createBounded(MAX_HEALTH_CAP, defaultMaxHealthCap(count), selectableMaxHealthCapCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #maxHealthCapConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<MaxHealthCap>> maxHealthCapConfigCodec(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.codec(MaxHealthCap.CODEC, MaxHealthCap.class, selectableMaxHealthCapCount(count));
    }

    /**
     * {@return the guarded network codec of {@link #maxHealthCapConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<MaxHealthCap>> maxHealthCapConfigStreamCodec(int installedCount) {
        int count = validCount(installedCount);
        return boundedStreamCodec(MaxHealthCap.values(), MaxHealthCap.class, selectableMaxHealthCapCount(count));
    }

    /**
     * {@return the default radiation dose config of an installed count, bounded to that count's selectable values}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<RadiationDose> radiationDoseConfig(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.createBounded(RADIATION_DOSE, defaultRadiationDose(count), selectableRadiationDoseCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #radiationDoseConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<RadiationDose>> radiationDoseConfigCodec(int installedCount) {
        int count = validCount(installedCount);
        return ModuleEnumConfig.codec(RadiationDose.CODEC, RadiationDose.class, selectableRadiationDoseCount(count));
    }

    /**
     * {@return the guarded network codec of {@link #radiationDoseConfig(int)}}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<RadiationDose>> radiationDoseConfigStreamCodec(int installedCount) {
        int count = validCount(installedCount);
        return boundedStreamCodec(RadiationDose.values(), RadiationDose.class, selectableRadiationDoseCount(count));
    }

    /**
     * {@return the largest heal suppression percentage an installed count may select}.
     *
     * @param installedCount number of installed units
     */
    public static int maxHealSuppressionPercent(int installedCount) {
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0 : MAX_HEAL_SUPPRESSION_PERCENT[installedCount - 1];
    }

    /**
     * {@return the largest drain in milli-percent an installed count may select}.
     *
     * @param installedCount number of installed units
     */
    public static int maxDrainMilliPercent(int installedCount) {
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0 : MAX_DRAIN_MILLI_PERCENT[installedCount - 1];
    }

    /**
     * {@return the largest accumulated cap percentage an installed count may select}.
     *
     * @param installedCount number of installed units
     */
    public static int maxCapPercent(int installedCount) {
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0 : MAX_CAP_PERCENT[installedCount - 1];
    }

    /**
     * {@return the largest radiation dose in micro-sieverts an installed count may select}.
     *
     * @param installedCount number of installed units
     */
    public static int maxDoseMicroSieverts(int installedCount) {
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0 : MAX_DOSE_MICRO_SIEVERTS[installedCount - 1];
    }

    /**
     * {@return the default heal suppression of an installed count, which is its largest selectable value}.
     */
    public static HealSuppression defaultHealSuppression(int installedCount) {
        return HealSuppression.byPercent(maxHealSuppressionPercent(installedCount));
    }

    /**
     * {@return the default drain of an installed count, which is its largest selectable value}.
     */
    public static MaxHealthDrain defaultMaxHealthDrain(int installedCount) {
        return MaxHealthDrain.byMilliPercent(maxDrainMilliPercent(installedCount));
    }

    /**
     * {@return the default accumulated cap of an installed count, which is its largest selectable value}.
     */
    public static MaxHealthCap defaultMaxHealthCap(int installedCount) {
        return MaxHealthCap.byPercent(maxCapPercent(installedCount));
    }

    /**
     * {@return the default radiation dose of an installed count, which is its largest selectable value}.
     */
    public static RadiationDose defaultRadiationDose(int installedCount) {
        return RadiationDose.byMicroSieverts(maxDoseMicroSieverts(installedCount));
    }

    /**
     * {@return the number of heal suppression values an installed count may select}.
     */
    public static int selectableHealSuppressionCount(int installedCount) {
        return countAtMost(HealSuppression.values(), maxHealSuppressionPercent(installedCount), HealSuppression::getPercent);
    }

    /**
     * {@return the number of drain values an installed count may select}.
     */
    public static int selectableMaxHealthDrainCount(int installedCount) {
        return countAtMost(MaxHealthDrain.values(), maxDrainMilliPercent(installedCount), MaxHealthDrain::getMilliPercent);
    }

    /**
     * {@return the number of accumulated cap values an installed count may select}.
     */
    public static int selectableMaxHealthCapCount(int installedCount) {
        return countAtMost(MaxHealthCap.values(), maxCapPercent(installedCount), MaxHealthCap::getPercent);
    }

    /**
     * {@return the number of radiation dose values an installed count may select}.
     */
    public static int selectableRadiationDoseCount(int installedCount) {
        return countAtMost(RadiationDose.values(), maxDoseMicroSieverts(installedCount), RadiationDose::getMicroSieverts);
    }

    /**
     * Clamps a heal suppression selection to the values the given installed count may select. An over-max selection (for
     * example after removing units) falls back to the count's default, which is its largest value.
     */
    public static HealSuppression clampHealSuppression(int installedCount, HealSuppression selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return HealSuppression.ZERO;
        }
        int maximum = maxHealSuppressionPercent(installedCount);
        return selected == null || selected.getPercent() > maximum ? defaultHealSuppression(installedCount) : selected;
    }

    /**
     * Clamps a drain selection to the values the given installed count may select.
     */
    public static MaxHealthDrain clampMaxHealthDrain(int installedCount, MaxHealthDrain selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return MaxHealthDrain.D0;
        }
        int maximum = maxDrainMilliPercent(installedCount);
        return selected == null || selected.getMilliPercent() > maximum ? defaultMaxHealthDrain(installedCount) : selected;
    }

    /**
     * Clamps an accumulated cap selection to the values the given installed count may select.
     */
    public static MaxHealthCap clampMaxHealthCap(int installedCount, MaxHealthCap selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return MaxHealthCap.C0;
        }
        int maximum = maxCapPercent(installedCount);
        return selected == null || selected.getPercent() > maximum ? defaultMaxHealthCap(installedCount) : selected;
    }

    /**
     * Clamps a radiation dose selection to the values the given installed count may select.
     */
    public static RadiationDose clampRadiationDose(int installedCount, RadiationDose selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return RadiationDose.R0;
        }
        int maximum = maxDoseMicroSieverts(installedCount);
        return selected == null || selected.getMicroSieverts() > maximum ? defaultRadiationDose(installedCount) : selected;
    }

    private static int validCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    private static <T> int countAtMost(T[] values, int maximum, java.util.function.ToIntFunction<T> value) {
        int count = 0;
        for (T candidate : values) {
            if (value.applyAsInt(candidate) <= maximum) {
                count++;
            }
        }
        return Math.max(1, count);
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
     * Absolute heal suppression choices at the default full tier. The installed count bounds how many choices are visible.
     */
    public enum HealSuppression implements IHasTextComponent, StringRepresentable {
        ZERO(0, "0%"),
        QUARTER(25, "25%"),
        HALF(50, "50%"),
        THREE_QUARTERS(75, "75%"),
        FULL(100, "100%");

        public static final HealSuppression[] VALUES = values();
        public static final Codec<HealSuppression> CODEC = StringRepresentable.fromEnum(HealSuppression::values);

        private final String serializedName;
        private final int percent;
        private final Component label;

        HealSuppression(int percent, String label) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.percent = percent;
            this.label = Component.literal(label);
        }

        public int getPercent() {
            return percent;
        }

        public static HealSuppression byPercent(int percent) {
            for (HealSuppression value : VALUES) {
                if (value.percent == percent) {
                    return value;
                }
            }
            return ZERO;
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

    /**
     * Absolute per-hit maximum health drain choices at the default full tier. The sparse set is limited to the meaningful
     * stops up
     * to 10%, so the native tweaker only ever shows a handful of readable labels instead of every half percent.
     */
    public enum MaxHealthDrain implements IHasTextComponent, StringRepresentable {
        D0(0, "0%"),
        D1(1_000, "1%"),
        D3(3_000, "3%"),
        D6(6_000, "6%"),
        D10(10_000, "10%");

        public static final MaxHealthDrain[] VALUES = values();
        public static final Codec<MaxHealthDrain> CODEC = StringRepresentable.fromEnum(MaxHealthDrain::values);

        private final String serializedName;
        private final int milliPercent;
        private final Component label;

        MaxHealthDrain(int milliPercent, String label) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.milliPercent = milliPercent;
            this.label = Component.literal(label);
        }

        public int getMilliPercent() {
            return milliPercent;
        }

        public double getPercent() {
            return milliPercent / 1_000.0D;
        }

        public static MaxHealthDrain byMilliPercent(int milliPercent) {
            for (MaxHealthDrain value : VALUES) {
                if (value.milliPercent == milliPercent) {
                    return value;
                }
            }
            return D0;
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

    /**
     * Absolute accumulated drain cap choices at the default full tier. The sparse set keeps the historical tier maxima as the
     * only
     * interesting stops, so one native slider row stays readable.
     */
    public enum MaxHealthCap implements IHasTextComponent, StringRepresentable {
        C0(0, "0%"),
        C10(10, "10%"),
        C20(20, "20%"),
        C35(35, "35%"),
        C50(50, "50%");

        public static final MaxHealthCap[] VALUES = values();
        public static final Codec<MaxHealthCap> CODEC = StringRepresentable.fromEnum(MaxHealthCap::values);

        private final String serializedName;
        private final int percent;
        private final Component label;

        MaxHealthCap(int percent, String label) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.percent = percent;
            this.label = Component.literal(label);
        }

        public int getPercent() {
            return percent;
        }

        public static MaxHealthCap byPercent(int percent) {
            for (MaxHealthCap value : VALUES) {
                if (value.percent == percent) {
                    return value;
                }
            }
            return C0;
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

    /**
     * Absolute radiation dose choices at the default full tier. Labels are bare numbers because the localized option name
     * already
     * carries the {@code mSv} unit; the sparse stops are 0, 5, 10, 20 and 40 mSv.
     */
    public enum RadiationDose implements IHasTextComponent, StringRepresentable {
        R0(0, "0"),
        R5(5_000, "5"),
        R10(10_000, "10"),
        R20(20_000, "20"),
        R40(40_000, "40");

        public static final RadiationDose[] VALUES = values();
        public static final Codec<RadiationDose> CODEC = StringRepresentable.fromEnum(RadiationDose::values);

        private final String serializedName;
        private final int microSieverts;
        private final Component label;

        RadiationDose(int microSieverts, String label) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.microSieverts = microSieverts;
            this.label = Component.literal(label);
        }

        public int getMicroSieverts() {
            return microSieverts;
        }

        public static RadiationDose byMicroSieverts(int microSieverts) {
            for (RadiationDose value : VALUES) {
                if (value.microSieverts == microSieverts) {
                    return value;
                }
            }
            return R0;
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
