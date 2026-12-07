package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;
import mekanism.api.annotations.ParametersAreNotNullByDefault;
import mekanism.api.gear.ICustomModule;
import mekanism.api.gear.IModule;
import mekanism.api.gear.ModuleData;
import mekanism.api.gear.config.ModuleBooleanConfig;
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
 * Gravitational Confinement Unit: pulls the targets recently engaged by this exact Atomic Edge towards the wielder and
 * blocks their supported teleports while the unit keeps paying for them.
 *
 * <p>The unit itself is a pure description of the configured strength. The installed count bounds the selectable pull
 * acceleration (0 to 0.05 blocks per tick for one unit, 0 to 0.1 for two) and the native boolean
 * {@link #PREVENT_TELEPORT} independently disables the teleport lock. The pull control is sparse (0, 0.025, 0.05, 0.075,
 * 0.1) so every selectable label fits the fixed native enum track. The selected acceleration is the actual pull. The two
 * mechanisms are independent: a zero pull with the lock enabled is a valid paid lock that never moves the target, and a
 * positive pull with the lock disabled moves the target without ever cancelling a teleport. Both disabled means no effect
 * and no price. The confinement radius is a separate installed-count selection.
 *
 * <p>One confined target costs
 * {@code ceil(basePerTick * max(pullRatio, preventTeleport ? 1 : 0))} for one server tick, where {@code basePerTick} is the
 * old full-power tier cost and {@code pullRatio} is the selected acceleration divided by the default acceleration of the
 * installed count. At the default selection the ratio is exactly one, so the historical price is reproduced exactly; a zero
 * pull with the lock enabled pays the full base price because the lock is the retained special mechanism.
 *
 * <p>The custom instance binds every control immutably when native Mekanism constructs it for a concrete installed module,
 * and native {@code Module} rebuilds that instance whenever a config is replaced, so the next server tick observes a tweaker
 * change without any static cache. This class intentionally holds no ticking, movement or event behavior of its own.
 */
@ParametersAreNotNullByDefault
public class GravitationalConfinementUnit implements ICustomModule<GravitationalConfinementUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 2;

    /**
     * Native Module Tweaker config selecting the confinement radius. This is an installed-count config, so the selectable
     * values grow with the number of installed units and the default is the maximum radius of that count.
     */
    public static final ResourceLocation CONFINEMENT_RANGE = MekanismArmory.id("confinement_range");

    /**
     * Native Module Tweaker config selecting the requested pull acceleration. This is an installed-count config and is
     * bounded to the maximal acceleration of the installed count.
     */
    public static final ResourceLocation PULL_ACCELERATION = MekanismArmory.id("pull_acceleration");

    /**
     * Native Module Tweaker boolean that independently enables the teleport lock. It defaults to true to retain the original
     * behaviour.
     */
    public static final ResourceLocation PREVENT_TELEPORT = MekanismArmory.id("prevent_teleport");

    /**
     * Energy one confined target costs for a single server tick at the default full tier for 1 and 2 installed units. Twenty
     * ticks are exactly
     * the 500000 / 1000000 J per second of the contract at the default selection.
     */
    private static final long[] ENERGY_PER_TICK = {25_000L, 50_000L};

    /**
     * Default/maximum velocity change, in blocks per tick, one paid server tick applies to a confined target at the full
     * tier for 1
     * and 2 installed units. The acceleration always points from the target to the wielder of the weapon.
     */
    private static final double[] ACCELERATION = {0.05D, 0.10D};

    /**
     * Radii each installed count may select, ordered from the smallest to the largest.
     */
    private static final Range[][] SELECTABLE_RANGES = {
          {Range.FOUR, Range.EIGHT},
          {Range.FOUR, Range.EIGHT, Range.TWELVE}
    };

    /**
     * Range selection bound to the installed module instance this custom module was created for, already clamped to the
     * radii of the installed count.
     */
    private final Range range;

    /**
     * Pull acceleration selection bound to this installed module instance, already clamped to the installed count.
     */
    private final PullAcceleration acceleration;

    /**
     * Whether the teleport lock is enabled for this installed module instance.
     */
    private final boolean preventTeleport;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced, which keeps all bound configs in sync with
     * the native module tweaker without a shared static cache.
     *
     * @param module installed module whose current configs supply the radius, pull and teleport lock
     */
    public GravitationalConfinementUnit(IModule<GravitationalConfinementUnit> module) {
        ModuleConfig<Range> rangeConfig = module.getConfig(CONFINEMENT_RANGE);
        int installedCount = module.getInstalledCount();
        //A missing config means the native default of this installed count, never the one-unit default
        this.range = clampRange(installedCount, rangeConfig == null ? defaultRange(installedCount) : rangeConfig.get());
        ModuleConfig<PullAcceleration> pullConfig = module.getConfig(PULL_ACCELERATION);
        this.acceleration = clampPullAcceleration(installedCount,
              pullConfig == null ? defaultPullAcceleration(installedCount) : pullConfig.get());
        ModuleConfig<Boolean> preventConfig = module.getConfig(PREVENT_TELEPORT);
        //A missing config means the historical behaviour of keeping the lock enabled
        this.preventTeleport = preventConfig == null || preventConfig.get();
    }

    /**
     * Adds only the new unit-specific native controls after the existing enabled and confinement radius configs. The
     * registry owner calls this so the positional config list of an existing save keeps its old entries.
     *
     * @param builder registry builder of this unit
     *
     * @return the same builder, for chaining
     */
    public static ModuleData.ModuleDataBuilder<GravitationalConfinementUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<GravitationalConfinementUnit> builder) {
        return builder
              .addInstalledCountConfig(GravitationalConfinementUnit::pullAccelerationConfig,
                    GravitationalConfinementUnit::pullAccelerationConfigCodec,
                    GravitationalConfinementUnit::pullAccelerationConfigStreamCodec)
              .addConfig(ModuleBooleanConfig.create(PREVENT_TELEPORT, true));
    }

    /**
     * {@return the installed-count pull acceleration config of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<PullAcceleration> pullAccelerationConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(PULL_ACCELERATION, defaultPullAcceleration(count),
              pullAccelerationChoiceCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #pullAccelerationConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<PullAcceleration>> pullAccelerationConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(PullAcceleration.CODEC, PullAcceleration.class, pullAccelerationChoiceCount(count));
    }

    /**
     * {@return the network codec of {@link #pullAccelerationConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<PullAcceleration>> pullAccelerationConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(PullAcceleration.STREAM_CODEC, PullAcceleration.class,
              pullAccelerationChoiceCount(count));
    }

    /**
     * {@return the range bound to this installed module instance, already clamped for the installed count}
     */
    public Range getRange() {
        return range;
    }

    /**
     * {@return the pull acceleration selection bound to this installed module instance}
     */
    public PullAcceleration getPullAcceleration() {
        return acceleration;
    }

    /**
     * {@return whether the teleport lock is enabled on this installed module instance}
     */
    public boolean isPreventTeleport() {
        return preventTeleport;
    }

    /**
     * {@return whether at least one of the two independent mechanisms is enabled}
     */
    public boolean hasConfiguredEffect() {
        return preventTeleport || getSelectedAcceleration() > 0.0D;
    }

    /**
     * {@return whether this installed module instance has any effect for the given installed count}
     *
     * @param installedCount number of installed units
     */
    public boolean hasConfiguredEffect(int installedCount) {
        return getConfiguredEnergyPerTick(installedCount) > 0L && hasConfiguredEffect();
    }

    /**
     * Gets the energy one confined target costs for one server tick, using every control configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return energy per target per tick in Joules
     */
    public long getConfiguredEnergyPerTick(int installedCount) {
        return configuredEnergyPerTick(installedCount, acceleration, preventTeleport);
    }

    /**
     * Gets the velocity change one paid server tick applies, using the pull configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return acceleration in blocks per tick
     */
    public double getConfiguredAcceleration(int installedCount) {
        return configuredAcceleration(installedCount, acceleration);
    }

    /**
     * Gets the confinement radius configured on this module instance for the given installed count.
     *
     * @param installedCount number of installed units
     *
     * @return configured radius, clamped to the radii the count may select, or {@code 0} for an invalid count
     */
    public int getConfiguredRange(int installedCount) {
        return clampedSelection(installedCount, range);
    }

    /**
     * Gets the energy one confined target costs for one server tick at the full tier.
     *
     * @param installedCount number of installed units
     *
     * @return energy per target per tick in Joules, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static long energyPerTick(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        return ENERGY_PER_TICK[installedCount - 1];
    }

    /**
     * Gets the default/maximum velocity change one paid server tick applies at the full tier.
     *
     * @param installedCount number of installed units
     *
     * @return acceleration in blocks per tick, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double acceleration(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return ACCELERATION[installedCount - 1];
    }

    /**
     * Gets the energy per second (twenty server ticks) of one confined target at the full tier.
     *
     * @param installedCount number of installed units
     *
     * @return energy per target per second in Joules
     */
    public static long energyPerSecond(int installedCount) {
        return energyPerTick(installedCount) * 20L;
    }

    /**
     * Gets the maximum radius of the given installed count, which is also its default selection.
     *
     * @param installedCount number of installed units
     *
     * @return maximum radius, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static int maximumRange(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        Range[] selectable = SELECTABLE_RANGES[installedCount - 1];
        return selectable[selectable.length - 1].getRadius();
    }

    /**
     * {@return the radii, from smallest to largest, the given installed count may select}.
     *
     * @param installedCount number of installed units
     */
    public static List<Range> selectableRanges(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return List.of();
        }
        return List.of(SELECTABLE_RANGES[installedCount - 1]);
    }

    /**
     * {@return the default radius of a count, which is the largest radius that count may select}.
     *
     * @param installedCount number of installed units
     */
    public static Range defaultRange(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return Range.FOUR;
        }
        Range[] selectable = SELECTABLE_RANGES[installedCount - 1];
        return selectable[selectable.length - 1];
    }

    /**
     * {@return the ordinal index of the default selection of a count in its bounded enum config}.
     *
     * @param installedCount number of installed units
     */
    public static int defaultSelectionIndex(int installedCount) {
        return defaultRange(installedCount).ordinal();
    }

    /**
     * {@return the number of selectable radii of a count, used as the bounded enum config size}.
     *
     * @param installedCount number of installed units
     */
    public static int selectableRangeCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount)) + 1;
    }

    /**
     * Clamps a range selection to the radii the given installed count may select, so a stale or downgraded selection can never
     * exceed the installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected range
     *
     * @return clamped range, or {@link Range#FOUR} for an invalid count
     */
    public static Range clampRange(int installedCount, Range selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return Range.FOUR;
        }
        Range[] selectable = SELECTABLE_RANGES[installedCount - 1];
        Range result = selected == null ? selectable[selectable.length - 1] : selected;
        //An out of range selection is clamped down to the closest radius the count may select, so a downgrade never widens
        int best = selectable[0].getRadius();
        int bestDistance = Math.abs(result.getRadius() - best);
        for (int i = 1; i < selectable.length; i++) {
            int distance = Math.abs(result.getRadius() - selectable[i].getRadius());
            //Ties resolve to the larger radius, which keeps a downgraded twelve at eight instead of four
            if (distance <= bestDistance) {
                best = selectable[i].getRadius();
                bestDistance = distance;
            }
        }
        return Range.byRadius(best);
    }

    /**
     * {@return the radius of the given selection clamped for the given installed count, or {@code 0} for an invalid count}.
     *
     * @param installedCount number of installed units
     * @param selected       selected range
     */
    public static int clampedSelection(int installedCount, Range selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampRange(installedCount, selected).getRadius();
    }

    /**
     * {@return the number of selectable pull accelerations of an installed count}.
     *
     * <p>The count is derived from the numeric cap rather than from the enum position, so deleting intermediate constants can
     * never desynchronize the bounded config size from the actual selectable values.
     *
     * @param installedCount number of installed units
     */
    public static int pullAccelerationChoiceCount(int installedCount) {
        int cap = defaultPullAcceleration(clampCount(installedCount)).getTenThousandths();
        int choices = 0;
        for (PullAcceleration value : PullAcceleration.VALUES) {
            if (value.getTenThousandths() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the default pull acceleration of an installed count, which is also its upper bound}.
     *
     * @param installedCount number of installed units
     */
    public static PullAcceleration defaultPullAcceleration(int installedCount) {
        return clampCount(installedCount) == 1 ? PullAcceleration.POINT_ZERO_FIVE : PullAcceleration.POINT_ONE;
    }

    /**
     * Clamps a pull selection so a stale or downgraded selection can never exceed the installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected acceleration
     *
     * @return clamped selection, never above the count's default/maximum
     */
    public static PullAcceleration clampPullAcceleration(int installedCount, PullAcceleration selected) {
        PullAcceleration maximum = defaultPullAcceleration(installedCount);
        int cap = maximum.getTenThousandths();
        if (selected == null || selected.getTenThousandths() > cap) {
            return maximum;
        }
        return selected;
    }

    /**
     * {@return the configured energy per tick for one selection and lock state, with the documented normalization}.
     *
     * @param installedCount number of installed units
     * @param selected       selected pull acceleration
     * @param prevent        whether the teleport lock is enabled
     */
    public static long configuredEnergyPerTick(int installedCount, PullAcceleration selected, boolean prevent) {
        long base = energyPerTick(installedCount);
        if (base <= 0L) {
            return 0L;
        }
        double pullRatio = accelerationRatio(installedCount, selected);
        double factor = Math.max(pullRatio, prevent ? 1.0D : 0.0D);
        if (!(factor > 0.0D)) {
            return 0L;
        }
        double scaled = base * factor;
        if (!Double.isFinite(scaled) || scaled <= 0.0D) {
            return 0L;
        }
        return Math.max(1L, (long) Math.ceil(scaled - 1.0E-6D));
    }

    private double getSelectedAcceleration() {
        return acceleration.getAcceleration();
    }

    private static double configuredAcceleration(int installedCount, PullAcceleration selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return clampPullAcceleration(installedCount, selected).getAcceleration();
    }

    private static double accelerationRatio(int installedCount, PullAcceleration selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        int maximum = defaultPullAcceleration(installedCount).getTenThousandths();
        if (maximum <= 0) {
            return 0.0D;
        }
        return (double) clampPullAcceleration(installedCount, selected).getTenThousandths() / maximum;
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Native Module Tweaker choices for the pull acceleration. The values are sparse absolute accelerations in blocks per
     * tick, not generic tiers, and each installed count only exposes the prefix up to its default/maximum. The labels are
     * only short numbers; the translated option name carries the unit.
     */
    public enum PullAcceleration implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        POINT_ZERO_TWO_FIVE(250),
        POINT_ZERO_FIVE(500),
        POINT_ZERO_SEVEN_FIVE(750),
        POINT_ONE(1_000);

        public static final PullAcceleration[] VALUES = values();
        public static final Codec<PullAcceleration> CODEC = StringRepresentable.fromEnum(PullAcceleration::values);
        public static final IntFunction<PullAcceleration> BY_ID = ByIdMap.continuous(PullAcceleration::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, PullAcceleration> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID,
              PullAcceleration::ordinal);

        private final String serializedName;
        private final int tenThousandths;
        private final Component label;

        PullAcceleration(int tenThousandths) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.tenThousandths = tenThousandths;
            this.label = Component.literal(formatDecimal(tenThousandths / 10_000.0D));
        }

        /**
         * {@return the acceleration in ten-thousandths of a block per tick, where 10000 is 1.0}
         */
        public int getTenThousandths() {
            return tenThousandths;
        }

        /**
         * {@return the acceleration in blocks per tick}
         */
        public double getAcceleration() {
            return tenThousandths / 10_000.0D;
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
     * Native Module Tweaker choices for the confinement radius. The radius is independent of the pull selection and the
     * teleport lock.
     */
    public enum Range implements IHasTextComponent, StringRepresentable {
        FOUR(4),
        EIGHT(8),
        TWELVE(12);

        public static final Range[] VALUES = values();
        public static final Codec<Range> CODEC = StringRepresentable.fromEnum(Range::values);
        //The network id is the enum ordinal; radii 4/8/12 are not a continuous index and cannot be used with ByIdMap
        public static final IntFunction<Range> BY_ID = ByIdMap.continuous(Range::ordinal, VALUES, ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, Range> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, Range::ordinal);

        private final String serializedName;
        private final int radius;
        private final Component label;

        Range(int radius) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.radius = radius;
            this.label = Component.literal(radius + "m");
        }

        /**
         * {@return the radius this choice represents, in blocks}
         */
        public int getRadius() {
            return radius;
        }

        /**
         * {@return the choice with the given radius}.
         *
         * @param radius radius in blocks; only 4, 8 and 12 exist
         */
        public static Range byRadius(int radius) {
            for (Range range : VALUES) {
                if (range.radius == radius) {
                    return range;
                }
            }
            return FOUR;
        }

        @Override
        public Component getTextComponent() {
            return label;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public String toString() {
            return serializedName + "(" + radius + ")";
        }
    }

    private static String formatDecimal(double value) {
        if (value == 0.0D) {
            return "0";
        }
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }
}
