package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import java.util.Locale;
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
 * Phase Penetration Unit: converts a fraction of the normal primary melee damage of the Atomic Edge into a part that passes
 * through armor, protection enchantments and resistance.
 *
 * <p>The unit does not add a second hit and does not add extra damage: it re-partitions the damage the native pipeline is
 * already processing, so the converted part simply never meets the armor stage, the resistance stage or the protection
 * enchantment stage while the rest of the hit is reduced exactly like vanilla. Shields, absorption, invulnerability frames,
 * totems and cancelled hits are untouched.
 *
 * <p>The installed unit count sets the base tier while the native module tweaker config selects the absolute converted
 * percentage; the selected value is the actual converted fraction. A zero selection or a disabled unit has no effect and
 * costs nothing.
 *
 * <p>{@link #PENETRATION} selects the absolute converted percentage. Its sparse choices ({@code 0, 10, 20, 35, 50, 70,
 * 100%}) keep every historical tier maximum selectable and their serialized names stable, are bounded by the installed
 * count (up to 35%/70%/100% for 1/2/3 units) and default to that count's existing maximum, so the default behaviour and
 * energy stay exactly unchanged. The selectable subset is derived by scanning the numeric cap instead of assuming a fixed
 * step. The actual fraction is {@code selectedPercent / 100} and the energy is
 * {@code ceil(base * selectedPercent / maximumPercent)}, where {@code base} is the old full-power tier cost. This is exact
 * for every default tier and avoids truncating a fractional proportional price.
 *
 * <p>The configured selection is bound immutably when Mekanism constructs the custom instance for a concrete installed
 * module, and native {@code Module} rebuilds that instance whenever a config is replaced, so the next attack observes a
 * tweaker change without any static cache. This class intentionally holds no event behavior of its own; the damage
 * re-partitioning lives in {@code PhasePenetrationCombat}.
 */
@ParametersAreNotNullByDefault
public class PhasePenetrationUnit implements ICustomModule<PhasePenetrationUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 3;

    /**
     * Native Module Tweaker config selecting the absolute converted damage percentage. Bounded by the installed count.
     */
    public static final ResourceLocation PENETRATION = MekanismArmory.id("penetration");

    /**
     * Maximum converted percentage for 1, 2 and 3 installed units at the default full tier.
     */
    private static final int[] PENETRATION_CAP = {35, 70, 100};

    /**
     * Energy consumed per successful primary hit by 1, 2 and 3 installed units at the default full tier.
     */
    private static final long[] ENERGY_COST = {120_000L, 240_000L, 360_000L};

    /**
     * Penetration selection bound to the installed module instance, already clamped to the cap of the installed count.
     */
    private final Penetration penetration;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced, which keeps the bound configs in sync
     * with the native module tweaker without a shared static cache.
     *
     * @param module installed module whose current configs supply the converted percentage
     */
    public PhasePenetrationUnit(IModule<PhasePenetrationUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<Penetration> penetrationConfig = module.getConfig(PENETRATION);
        this.penetration = clampPenetration(installedCount,
              penetrationConfig == null ? defaultPenetration(installedCount) : penetrationConfig.get());
    }

    /**
     * {@return the penetration selection bound to this installed module instance}
     */
    public Penetration getPenetration() {
        return penetration;
    }

    /**
     * Gets the fraction of the normal primary melee damage this installed unit converts for the given installed count,
     * using the selected absolute percentage configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return converted fraction between {@code 0} and {@code 1}
     */
    public double getConfiguredPenetrationFraction(int installedCount) {
        return penetrationFraction(installedCount, penetration);
    }

    /**
     * Gets the energy cost of one successful primary hit for the given installed count, using the selected absolute
     * percentage configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules
     */
    public long getConfiguredEnergyCost(int installedCount) {
        return energyCost(installedCount, penetration);
    }

    /**
     * Gets the converted damage fraction for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return converted fraction, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double penetrationFraction(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return PENETRATION_CAP[installedCount - 1] / 100.0D;
    }

    /**
     * Gets the energy cost of one successful primary hit for the given installed unit count at the default full tier.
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
     * Gets the converted damage fraction for the given installed unit count and absolute selection.
     *
     * @param installedCount number of installed units
     * @param selected       selected absolute penetration percentage
     *
     * @return converted fraction between {@code 0} and {@code 1}
     */
    public static double penetrationFraction(int installedCount, Penetration selected) {
        return clampedPenetration(installedCount, selected) / 100.0D;
    }

    /**
     * Gets the energy cost of one successful primary hit for the given installed unit count and absolute selection.
     *
     * <p>The default selection is the maximum of the count, which keeps every existing tier energy exactly unchanged. A
     * smaller selection scales the energy proportionally as {@code ceil(base * selected / maximum)}, so a fractional
     * proportional price is never truncated below the exact share.
     *
     * @param installedCount number of installed units
     * @param selected       selected absolute penetration percentage
     *
     * @return energy cost in Joules, or {@code 0} if the count is invalid or the selection is zero
     */
    public static long energyCost(int installedCount, Penetration selected) {
        int maximum = maximumPenetration(installedCount);
        if (maximum <= 0) {
            return 0L;
        }
        int chosen = clampedPenetration(installedCount, selected);
        return Math.ceilDiv(energyCost(installedCount) * chosen, (long) maximum);
    }

    /**
     * {@return the maximum selectable penetration percentage of an installed count, which is also its default}.
     *
     * @param installedCount number of installed units
     */
    public static int maximumPenetration(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return PENETRATION_CAP[installedCount - 1];
    }

    /**
     * {@return the default penetration selection of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Penetration defaultPenetration(int installedCount) {
        int maximum = maximumPenetration(installedCount);
        return maximum <= 0 ? Penetration.PERCENT_0 : Penetration.byPercent(maximum);
    }

    /**
     * {@return the number of selectable penetration values of an installed count, derived by scanning the numeric cap}.
     *
     * @param installedCount number of installed units
     */
    public static int selectablePenetrationCount(int installedCount) {
        int maximum = maximumPenetration(installedCount);
        if (maximum <= 0) {
            return 1;
        }
        int count = 0;
        for (Penetration value : Penetration.VALUES) {
            if (value.getPercent() <= maximum) {
                count++;
            }
        }
        return count;
    }

    /**
     * Clamps a penetration selection to the cap of the given installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected penetration percentage
     *
     * @return clamped selection, or {@link Penetration#PERCENT_0} for an invalid count or a missing selection
     */
    public static Penetration clampPenetration(int installedCount, Penetration selected) {
        int maximum = maximumPenetration(installedCount);
        if (maximum <= 0 || selected == null) {
            return Penetration.PERCENT_0;
        }
        return Penetration.byPercent(Math.min(selected.getPercent(), maximum));
    }

    /**
     * {@return the selected penetration percentage clamped for the given installed count, or {@code 0} for an invalid count}.
     *
     * @param installedCount number of installed units
     * @param selected       selected penetration percentage
     */
    public static int clampedPenetration(int installedCount, Penetration selected) {
        return clampPenetration(installedCount, selected).getPercent();
    }

    /**
     * Adds the native tuning configs of this unit to the given registry builder. Main appends these after the existing
     * configs, so the native saved config order of older weapons stays intact.
     *
     * @param builder registry builder of this module
     *
     * @return the given builder
     */
    public static ModuleData.ModuleDataBuilder<PhasePenetrationUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<PhasePenetrationUnit> builder) {
        return builder.addInstalledCountConfig(
              PhasePenetrationUnit::penetrationConfig,
              PhasePenetrationUnit::penetrationConfigCodec,
              PhasePenetrationUnit::penetrationConfigStreamCodec);
    }

    /**
     * {@return the installed-count penetration config of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<Penetration> penetrationConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(PENETRATION, defaultPenetration(count), selectablePenetrationCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #penetrationConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<Penetration>> penetrationConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(Penetration.CODEC, Penetration.class, selectablePenetrationCount(count));
    }

    /**
     * {@return the network codec of {@link #penetrationConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<Penetration>> penetrationConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(Penetration.STREAM_CODEC, Penetration.class, selectablePenetrationCount(count));
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Native Module Tweaker choices for the absolute converted damage percentage. The sparse values keep every historical
     * tier maximum (35/70/100%) selectable and their serialized names stable.
     */
    public enum Penetration implements IHasTextComponent, StringRepresentable {
        PERCENT_0(0),
        PERCENT_10(10),
        PERCENT_20(20),
        PERCENT_35(35),
        PERCENT_50(50),
        PERCENT_70(70),
        PERCENT_100(100);

        public static final Penetration[] VALUES = values();
        public static final Codec<Penetration> CODEC = StringRepresentable.fromEnum(Penetration::values);
        public static final IntFunction<Penetration> BY_ID = ByIdMap.continuous(Penetration::ordinal, VALUES, ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, Penetration> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, Penetration::ordinal);

        private final String serializedName;
        private final int percent;
        private final Component label;

        Penetration(int percent) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.percent = percent;
            this.label = Component.literal(Integer.toString(percent));
        }

        /**
         * {@return the converted damage percentage this choice requests}
         */
        public int getPercent() {
            return percent;
        }

        /**
         * {@return the choice with the given percentage}.
         *
         * @param percent requested percentage
         */
        public static Penetration byPercent(int percent) {
            for (Penetration value : VALUES) {
                if (value.percent == percent) {
                    return value;
                }
            }
            return PERCENT_0;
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
