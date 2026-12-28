package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import java.util.function.IntFunction;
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
import net.minecraft.util.ByIdMap;
import net.minecraft.util.StringRepresentable;

/**
 * Radiation Projection Unit: turns the rifle's radiation mode into a continuous laser with a periodic Mekanism radiation dose. When a
 * Laser Amplification Unit is enabled, that separate unit adds bonus laser damage to the same first collision.
 *
 * <p>The selected dose is the actual dose of one shot: 0/10/20/40 mSv, bounded by the installed count to 0..10, 0..20 and
 * 0..40 with the cap as default. Every 10 mSv costs 100,000 J and 1 mB of spent nuclear waste, so the shot price is
 * {@code 100,000 J * (selected / 10)} and {@code selected / 10 mB} ({@code ceil} keeps a non-multiple exact). A zero
 * selection is inert and free, which also
 * removes the radiation mode from the cycle. The dose itself is handed to Mekanism's native {@code IRadiationManager}, which
 * keeps its own shielding, enable checks, decay and persistence; this unit never creates an environmental radiation source.
 * Any laser-amplifier damage and its energy surcharge are independent of the dose and do not change the waste cost.
 *
 * <p>A missing config means the native default of the current installed count. Native {@code Module} rebuilds this instance
 * whenever the config list is replaced, so the next shot observes a tweaker change without a cache.
 */
@ParametersAreNotNullByDefault
public class RadiationProjectionUnit implements ICustomModule<RadiationProjectionUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 3;

    /**
     * Native Module Tweaker config selecting the beam dose. Installed-count bounded, default = cap.
     */
    public static final ResourceLocation RADIATION_BEAM_DOSE = MekanismArmory.id("radiation_beam_dose");

    /**
     * Ticks between two radiation shots.
     */
    public static final int SHOT_INTERVAL_TICKS = 1;
    /** One dose and fuel payment sustain ten server ticks of direct irradiation. */
    public static final int PULSE_TICKS = 10;

    /**
     * Maximum beam reach in blocks.
     */
    public static final int BEAM_RANGE = 32;

    /**
     * Dose, in mSv, that one energy and one waste unit pay for.
     */
    public static final int MILLISIEVERTS_PER_CHARGE_STEP = 10;

    /**
     * Energy of one {@link #MILLISIEVERTS_PER_CHARGE_STEP dose step} at the full tier.
     */
    public static final long ENERGY_PER_CHARGE_STEP = 100_000L;

    /**
     * Spent nuclear waste used by one {@link #MILLISIEVERTS_PER_CHARGE_STEP dose step} at the full tier.
     */
    public static final int WASTE_PER_CHARGE_STEP = 1;

    /**
     * Selectable dose cap in mSv for 1, 2 and 3 installed units.
     */
    private static final int[] MAX_DOSE = {10, 20, 40};

    /**
     * Selection used when an installed count is invalid, i.e. outside {@code 1..}{@link #MAX_STACK_SIZE}.
     */
    private static final Dose FALLBACK_DEFAULT = Dose.ZERO;

    /**
     * Dose selection bound to this installed module instance, already clamped to its count.
     */
    private final Dose dose;

    /**
     * Creates the custom instance for a concrete installed module.
     *
     * @param module installed module whose current config supplies the dose
     */
    public RadiationProjectionUnit(IModule<RadiationProjectionUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<Dose> config = module.getConfig(RADIATION_BEAM_DOSE);
        this.dose = clampDose(installedCount, config == null ? defaultDose(installedCount) : config.get());
    }

    /**
     * Appends the installed-count dose config after the native enabled switch.
     *
     * @param builder registry builder of this unit
     *
     * @return the same builder
     */
    public static ModuleData.ModuleDataBuilder<RadiationProjectionUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<RadiationProjectionUnit> builder) {
        return builder.addInstalledCountConfig(RadiationProjectionUnit::doseConfig,
              RadiationProjectionUnit::doseConfigCodec, RadiationProjectionUnit::doseConfigStreamCodec);
    }

    /**
     * {@return the loaded module's dose selection, clamped by its installed count}.
     *
     * @param module installed module, never {@code null}
     */
    public static Dose selection(IModule<RadiationProjectionUnit> module) {
        ModuleConfig<Dose> config = module.getConfig(RADIATION_BEAM_DOSE);
        int installedCount = module.getInstalledCount();
        return clampDose(installedCount, config == null ? defaultDose(installedCount) : config.get());
    }

    /**
     * Clamps a dose selection to the cap of an installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected dose
     *
     * @return clamped selection; the cap for a missing selection, {@link #FALLBACK_DEFAULT} for an invalid count
     */
    public static Dose clampDose(int installedCount, Dose selected) {
        int cap = maximumDose(installedCount);
        if (cap < 0) {
            return FALLBACK_DEFAULT;
        }
        if (selected == null || selected.getMillisieverts() > cap) {
            return Dose.byMillisieverts(cap);
        }
        return selected;
    }

    /**
     * {@return the dose selection bound to this instance, already clamped to its installed count}
     */
    public Dose getDose() {
        return dose;
    }

    /**
     * {@return the configured dose in mSv at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredDose(int installedCount) {
        return clampedMilliSieverts(installedCount, dose);
    }

    /**
     * {@return the configured shot energy in Joules at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public long getConfiguredEnergyCost(int installedCount) {
        return energyCost(installedCount, dose);
    }

    /**
     * {@return the configured spent nuclear waste in mB at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredWasteCost(int installedCount) {
        return wasteCost(installedCount, dose);
    }

    /**
     * {@return the largest dose in mSv an installed count may select, or {@code -1} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static int maximumDose(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return -1;
        }
        return MAX_DOSE[installedCount - 1];
    }

    /**
     * {@return the default dose of an installed count, which is its cap, or {@link #FALLBACK_DEFAULT} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static Dose defaultDose(int installedCount) {
        int cap = maximumDose(installedCount);
        return cap < 0 ? FALLBACK_DEFAULT : Dose.byMillisieverts(cap);
    }

    /**
     * {@return the number of selectable options of an installed count, used as the native bounded size}
     *
     * @param installedCount number of installed units
     */
    public static int selectableCount(int installedCount) {
        int cap = maximumDose(installedCount);
        if (cap < 0) {
            return Dose.VALUES.length;
        }
        int choices = 0;
        for (Dose value : Dose.VALUES) {
            if (value.getMillisieverts() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the clamped dose in mSv at the given installed count}
     *
     * @param installedCount number of installed units
     * @param selected       selected dose
     */
    public static int clampedMilliSieverts(int installedCount, Dose selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampDose(installedCount, selected).getMillisieverts();
    }

    /**
     * {@return the shot energy of the clamped selected dose; zero for a zero dose}
     *
     * @param installedCount number of installed units
     * @param selected       selected dose
     */
    public static long energyCost(int installedCount, Dose selected) {
        int dose = clampedMilliSieverts(installedCount, selected);
        if (dose <= 0) {
            return 0L;
        }
        return Math.ceilDiv(ENERGY_PER_CHARGE_STEP * dose, MILLISIEVERTS_PER_CHARGE_STEP);
    }

    /**
     * {@return the spent nuclear waste in mB of the clamped selected dose; zero for a zero dose}
     *
     * @param installedCount number of installed units
     * @param selected       selected dose
     */
    public static int wasteCost(int installedCount, Dose selected) {
        int dose = clampedMilliSieverts(installedCount, selected);
        if (dose <= 0) {
            return 0;
        }
        return Math.ceilDiv(WASTE_PER_CHARGE_STEP * dose, MILLISIEVERTS_PER_CHARGE_STEP);
    }

    /**
     * {@return the installed-count dose config of a count, defaulting to the cap and bounded to its options}
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<Dose> doseConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(RADIATION_BEAM_DOSE, defaultDose(count), selectableCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #doseConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<Dose>> doseConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(Dose.CODEC, Dose.class, selectableCount(count));
    }

    /**
     * {@return the network codec of {@link #doseConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<Dose>> doseConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(Dose.STREAM_CODEC, Dose.class, selectableCount(count));
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Beam dose choices in mSv. The stable serialized names are {@code dose_<n>} and the label is the plain number, because
     * the translated config name already carries the unit.
     */
    public enum Dose implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        TEN(10),
        TWENTY(20),
        FORTY(40);

        public static final Dose[] VALUES = values();
        public static final Codec<Dose> CODEC = StringRepresentable.fromEnum(Dose::values);
        public static final IntFunction<Dose> BY_ID = ByIdMap.continuous(Dose::ordinal, VALUES, ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, Dose> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, Dose::ordinal);

        private final String serializedName;
        private final int millisieverts;
        private final Component label;

        Dose(int millisieverts) {
            this.serializedName = "dose_" + millisieverts;
            this.millisieverts = millisieverts;
            this.label = Component.literal(Integer.toString(millisieverts));
        }

        /**
         * {@return the dose in mSv}
         */
        public int getMillisieverts() {
            return millisieverts;
        }

        /**
         * {@return the dose in Sv for the native radiation manager}
         */
        public double getSieverts() {
            return millisieverts / 1_000.0D;
        }

        /**
         * {@return the choice with the given dose, or {@link #ZERO} when no choice has it}
         *
         * @param millisieverts dose in mSv
         */
        public static Dose byMillisieverts(int millisieverts) {
            for (Dose value : VALUES) {
                if (value.millisieverts == millisieverts) {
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
}
