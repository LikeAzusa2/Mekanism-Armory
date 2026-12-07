package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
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
 * Kinetic Firing Unit: enables the three projectile modes of the rifle and tunes their shared shot interval plus the
 * armor-piercing and explosive behavior.
 *
 * <p>Three native installed-count bounded enum configs follow the enabled switch:
 * <ul>
 *     <li>{@link #KINETIC_SHOT_INTERVAL}: 240/400/680 RPM, selectable at every installed count; default 680 RPM.
 *     The scheduler uses 17 interval units per tick to preserve fractional-tick cadence.</li>
 *     <li>{@link #KINETIC_ARMOR_PENETRATION}: 0/25/50/75%, cap 25/50/75% for 1/2/3 units, default = cap. The selected share
 *     only reduces the armor and toughness reduction of this hit; no attribute is modified permanently.</li>
 *     <li>{@link #KINETIC_BLAST_RADIUS}: 0/2/3/4 blocks, cap 2/3/4 blocks for 1/2/3 units, default = cap. Zero disables
 *     splash only and keeps the direct hit and the full shot price.</li>
 * </ul>
 *
 * <p>The per-tier damage and energy of every kinetic mode are fixed by the installed count and independent of these
 * tunables; {@link #modeTier(IModule, GunMode)} maps the selected firing mode to its 1-based tier. The projectile itself,
 * its collision, round consumption and payment live in combat; this class only describes the configured numbers.
 *
 * <p>A missing config means the native default of the current installed count. Native {@code Module} rebuilds this instance
 * whenever the config list is replaced, so the next shot observes a tweaker change without a cache.
 */
@ParametersAreNotNullByDefault
public class KineticFiringUnit implements ICustomModule<KineticFiringUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 3;

    /**
     * Native Module Tweaker config selecting RPM; the existing saved key and position are retained.
     */
    public static final ResourceLocation KINETIC_SHOT_INTERVAL = MekanismArmory.id("kinetic_shot_interval");

    /**
     * Native Module Tweaker config selecting the armor penetration of the hit. Installed-count bounded, default = cap.
     */
    public static final ResourceLocation KINETIC_ARMOR_PENETRATION = MekanismArmory.id("kinetic_armor_penetration");

    /**
     * Native Module Tweaker config selecting the explosive blast radius. Installed-count bounded, default = cap.
     */
    public static final ResourceLocation KINETIC_BLAST_RADIUS = MekanismArmory.id("kinetic_blast_radius");

    /**
     * Fallback shot interval of a weapon without an enabled kinetic unit.
     */
    public static final int FALLBACK_INTERVAL_TICKS = 10;

    /**
     * Projectile reach in blocks before gravity takes over.
     */
    public static final double PROJECTILE_RANGE = 96.0D;

    /**
     * Selectable penetration cap in percent for 1, 2 and 3 installed units.
     */
    private static final int[] MAX_PENETRATION_PERCENT = {25, 50, 75};

    /**
     * Selectable blast radius cap in blocks for 1, 2 and 3 installed units.
     */
    private static final int[] MAX_BLAST_RADIUS = {2, 3, 4};

    /**
     * Selection used when an installed count is invalid, i.e. outside {@code 1..}{@link #MAX_STACK_SIZE}.
     */
    private static final ArmorPenetration FALLBACK_PENETRATION = ArmorPenetration.ZERO;
    private static final BlastRadius FALLBACK_BLAST_RADIUS = BlastRadius.ZERO;

    /**
     * Direct hit damage of the NORMAL, ARMOR_PIERCING and EXPLOSIVE mode for 1, 2 and 3 installed units.
     */
    private static final int[] NORMAL_DAMAGE = {16, 24, 32};
    private static final int[] ARMOR_PIERCING_DAMAGE = {12, 18, 24};
    private static final int[] EXPLOSIVE_DAMAGE = {8, 12, 16};

    /**
     * Centre blast damage of the EXPLOSIVE mode for 1, 2 and 3 installed units; it falls off linearly to the radius edge.
     */
    private static final int[] EXPLOSIVE_CENTRE_BLAST_DAMAGE = {12, 18, 24};

    /**
     * Shot energy of the NORMAL, ARMOR_PIERCING and EXPLOSIVE mode for 1, 2 and 3 installed units.
     */
    private static final long[] NORMAL_ENERGY = {20_000L, 40_000L, 80_000L};
    private static final long[] ARMOR_PIERCING_ENERGY = {40_000L, 80_000L, 160_000L};
    private static final long[] EXPLOSIVE_ENERGY = {100_000L, 200_000L, 400_000L};

    /**
     * Shot interval selection bound to this installed module instance.
     */
    private final ShotInterval shotInterval;

    /**
     * Armor penetration selection bound to this installed module instance, already clamped to its count.
     */
    private final ArmorPenetration armorPenetration;

    /**
     * Blast radius selection bound to this installed module instance, already clamped to its count.
     */
    private final BlastRadius blastRadius;

    /**
     * Creates the custom instance for a concrete installed module.
     *
     * @param module installed module whose current configs supply the three tunables
     */
    public KineticFiringUnit(IModule<KineticFiringUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<ShotInterval> intervalConfig = module.getConfig(KINETIC_SHOT_INTERVAL);
        this.shotInterval = intervalConfig == null ? ShotInterval.RPM_680 : intervalConfig.get();
        ModuleConfig<ArmorPenetration> penetrationConfig = module.getConfig(KINETIC_ARMOR_PENETRATION);
        this.armorPenetration = clampArmorPenetration(installedCount,
              penetrationConfig == null ? defaultArmorPenetration(installedCount) : penetrationConfig.get());
        ModuleConfig<BlastRadius> radiusConfig = module.getConfig(KINETIC_BLAST_RADIUS);
        this.blastRadius = clampBlastRadius(installedCount,
              radiusConfig == null ? defaultBlastRadius(installedCount) : radiusConfig.get());
    }

    /**
     * Appends the three installed-count configs after the native enabled switch, in the fixed saved-data order
     * interval, penetration, radius.
     *
     * @param builder registry builder of this unit
     *
     * @return the same builder
     */
    public static ModuleData.ModuleDataBuilder<KineticFiringUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<KineticFiringUnit> builder) {
        return builder
              .addInstalledCountConfig(KineticFiringUnit::shotIntervalConfig, KineticFiringUnit::shotIntervalConfigCodec,
                    KineticFiringUnit::shotIntervalConfigStreamCodec)
              .addInstalledCountConfig(KineticFiringUnit::armorPenetrationConfig,
                    KineticFiringUnit::armorPenetrationConfigCodec, KineticFiringUnit::armorPenetrationConfigStreamCodec)
              .addInstalledCountConfig(KineticFiringUnit::blastRadiusConfig, KineticFiringUnit::blastRadiusConfigCodec,
                    KineticFiringUnit::blastRadiusConfigStreamCodec);
    }

    /**
     * {@return the loaded module's shot interval}.
     *
     * @param module installed module, never {@code null}
     */
    public static ShotInterval intervalSelection(IModule<KineticFiringUnit> module) {
        ModuleConfig<ShotInterval> config = module.getConfig(KINETIC_SHOT_INTERVAL);
        return config == null ? ShotInterval.RPM_680 : config.get();
    }

    /**
     * {@return the loaded module's armor penetration selection, clamped by its installed count}.
     *
     * @param module installed module, never {@code null}
     */
    public static ArmorPenetration penetrationSelection(IModule<KineticFiringUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<ArmorPenetration> config = module.getConfig(KINETIC_ARMOR_PENETRATION);
        return clampArmorPenetration(installedCount, config == null ? defaultArmorPenetration(installedCount) : config.get());
    }

    /**
     * {@return the loaded module's blast radius selection, clamped by its installed count}.
     *
     * @param module installed module, never {@code null}
     */
    public static BlastRadius radiusSelection(IModule<KineticFiringUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<BlastRadius> config = module.getConfig(KINETIC_BLAST_RADIUS);
        return clampBlastRadius(installedCount, config == null ? defaultBlastRadius(installedCount) : config.get());
    }

    /**
     * Clamps an armor penetration selection to the cap of an installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected penetration
     *
     * @return clamped selection; the cap for a missing selection, {@link #FALLBACK_PENETRATION} for an invalid count
     */
    public static ArmorPenetration clampArmorPenetration(int installedCount, ArmorPenetration selected) {
        int cap = maximumPenetrationPercent(installedCount);
        if (cap < 0) {
            return FALLBACK_PENETRATION;
        }
        if (selected == null || selected.getPercent() > cap) {
            return ArmorPenetration.byPercent(cap);
        }
        return selected;
    }

    /**
     * Clamps a blast radius selection to the cap of an installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected radius
     *
     * @return clamped selection; the cap for a missing selection, {@link #FALLBACK_BLAST_RADIUS} for an invalid count
     */
    public static BlastRadius clampBlastRadius(int installedCount, BlastRadius selected) {
        int cap = maximumBlastRadius(installedCount);
        if (cap < 0) {
            return FALLBACK_BLAST_RADIUS;
        }
        if (selected == null || selected.getRadius() > cap) {
            return BlastRadius.byRadius(cap);
        }
        return selected;
    }

    /**
     * {@return the shot interval selection bound to this instance}
     */
    public ShotInterval getShotInterval() {
        return shotInterval;
    }

    /**
     * {@return the armor penetration selection bound to this instance, already clamped to its count}
     */
    public ArmorPenetration getArmorPenetration() {
        return armorPenetration;
    }

    /**
     * {@return the blast radius selection bound to this instance, already clamped to its count}
     */
    public BlastRadius getBlastRadius() {
        return blastRadius;
    }

    /**
     * {@return the configured shot interval in ticks}
     */
    public int getConfiguredInterval() {
        return shotInterval.getTicks();
    }

    /**
     * {@return the configured armor penetration fraction in {@code [0, 1]} at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public double getConfiguredPenetration(int installedCount) {
        return penetration(installedCount, armorPenetration);
    }

    /**
     * {@return the configured blast radius in blocks at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredBlastRadius(int installedCount) {
        return clampedBlastRadius(installedCount, blastRadius);
    }

    /**
     * {@return the loaded module's current extension count, or {@code 0} for an invalid count}
     *
     * @param module installed module, never {@code null}
     */
    public static int tier(IModule<KineticFiringUnit> module) {
        int installedCount = module.getInstalledCount();
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0 : installedCount;
    }

    /**
     * {@return the loaded module's configured shot interval in ticks}
     *
     * @param module installed module, never {@code null}
     */
    public static int interval(IModule<KineticFiringUnit> module) {
        return intervalSelection(module).getTicks();
    }

    /**
     * {@return the loaded module's configured armor penetration fraction in {@code [0, 1]}}
     *
     * @param module installed module, never {@code null}
     */
    public static double configuredPenetrationFraction(IModule<KineticFiringUnit> module) {
        return penetration(module.getInstalledCount(), penetrationSelection(module));
    }

    /**
     * {@return the loaded module's configured blast radius in blocks}
     *
     * @param module installed module, never {@code null}
     */
    public static int configuredBlastRadius(IModule<KineticFiringUnit> module) {
        return clampedBlastRadius(module.getInstalledCount(), radiusSelection(module));
    }

    /**
     * {@return the fixed direct hit damage of the selected kinetic mode at the given installed count, or {@code 0} for a
     * non-kinetic mode or an invalid count}
     *
     * @param installedCount number of installed units, 1..3
     * @param mode           firing mode
     */
    public static int directDamage(int installedCount, GunMode mode) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        int index = installedCount - 1;
        return switch (mode) {
            case NORMAL -> NORMAL_DAMAGE[index];
            case ARMOR_PIERCING -> ARMOR_PIERCING_DAMAGE[index];
            case EXPLOSIVE -> EXPLOSIVE_DAMAGE[index];
            default -> 0;
        };
    }

    /**
     * {@return the tier used by the per-tier data of a firing mode, which is the extension count for a kinetic mode and
     * {@code 0} otherwise}
     *
     * @param module installed module, never {@code null}
     * @param mode   firing mode
     */
    public static int modeTier(IModule<KineticFiringUnit> module, GunMode mode) {
        return modeTier(tier(module), mode);
    }

    /**
     * {@return the fixed direct hit damage of the given mode at the loaded module's tier}
     *
     * @param module installed module, never {@code null}
     * @param mode   firing mode
     */
    public static int directDamage(IModule<KineticFiringUnit> module, GunMode mode) {
        return directDamage(tier(module), mode);
    }

    /**
     * {@return the fixed shot energy of the given mode at the loaded module's tier}
     *
     * @param module installed module, never {@code null}
     * @param mode   firing mode
     */
    public static long shotEnergy(IModule<KineticFiringUnit> module, GunMode mode) {
        return shotEnergy(tier(module), mode);
    }

    /**
     * {@return the fixed centre blast damage of the EXPLOSIVE mode at the given installed count, or {@code 0} for another
     * mode or an invalid count}
     *
     * @param installedCount number of installed units, 1..3
     * @param mode           firing mode
     */
    public static int centreBlastDamage(int installedCount, GunMode mode) {
        if (mode != GunMode.EXPLOSIVE || installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return EXPLOSIVE_CENTRE_BLAST_DAMAGE[installedCount - 1];
    }

    /**
     * {@return the fixed shot energy of the selected kinetic mode at the given installed count, or {@code 0} for a
     * non-kinetic mode or an invalid count}
     *
     * @param installedCount number of installed units, 1..3
     * @param mode           firing mode
     */
    public static long shotEnergy(int installedCount, GunMode mode) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        int index = installedCount - 1;
        return switch (mode) {
            case NORMAL -> NORMAL_ENERGY[index];
            case ARMOR_PIERCING -> ARMOR_PIERCING_ENERGY[index];
            case EXPLOSIVE -> EXPLOSIVE_ENERGY[index];
            default -> 0L;
        };
    }

    /**
     * {@return the tier used by the per-tier data of a firing mode, which is the installed count for a kinetic mode and
     * {@code 0} otherwise}
     *
     * @param installedCount number of installed units
     * @param mode           firing mode
     */
    public static int modeTier(int installedCount, GunMode mode) {
        return isKineticMode(mode) && installedCount >= 1 && installedCount <= MAX_STACK_SIZE ? installedCount : 0;
    }

    /**
     * {@return whether the firing mode is served by this unit}
     *
     * @param mode firing mode
     */
    public static boolean isKineticMode(GunMode mode) {
        return mode == GunMode.NORMAL || mode == GunMode.ARMOR_PIERCING || mode == GunMode.EXPLOSIVE;
    }

    /**
     * {@return the largest armor penetration percentage an installed count may select, or {@code -1} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static int maximumPenetrationPercent(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return -1;
        }
        return MAX_PENETRATION_PERCENT[installedCount - 1];
    }

    /**
     * {@return the largest blast radius in blocks an installed count may select, or {@code -1} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static int maximumBlastRadius(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return -1;
        }
        return MAX_BLAST_RADIUS[installedCount - 1];
    }

    /**
     * {@return the default armor penetration of an installed count, which is its cap, or {@link #FALLBACK_PENETRATION} for
     * an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static ArmorPenetration defaultArmorPenetration(int installedCount) {
        int cap = maximumPenetrationPercent(installedCount);
        return cap < 0 ? FALLBACK_PENETRATION : ArmorPenetration.byPercent(cap);
    }

    /**
     * {@return the default blast radius of an installed count, which is its cap, or {@link #FALLBACK_BLAST_RADIUS} for an
     * invalid count}
     *
     * @param installedCount number of installed units
     */
    public static BlastRadius defaultBlastRadius(int installedCount) {
        int cap = maximumBlastRadius(installedCount);
        return cap < 0 ? FALLBACK_BLAST_RADIUS : BlastRadius.byRadius(cap);
    }

    /**
     * {@return the number of selectable armor penetration options of an installed count}
     *
     * @param installedCount number of installed units
     */
    public static int selectablePenetrationCount(int installedCount) {
        int cap = maximumPenetrationPercent(installedCount);
        if (cap < 0) {
            return ArmorPenetration.VALUES.length;
        }
        int choices = 0;
        for (ArmorPenetration value : ArmorPenetration.VALUES) {
            if (value.getPercent() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the number of selectable blast radius options of an installed count}
     *
     * @param installedCount number of installed units
     */
    public static int selectableBlastRadiusCount(int installedCount) {
        int cap = maximumBlastRadius(installedCount);
        if (cap < 0) {
            return BlastRadius.VALUES.length;
        }
        int choices = 0;
        for (BlastRadius value : BlastRadius.VALUES) {
            if (value.getRadius() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the clamped armor penetration percentage at the given installed count}
     *
     * @param installedCount number of installed units
     * @param selected       selected penetration
     */
    public static int clampedPenetrationPercent(int installedCount, ArmorPenetration selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampArmorPenetration(installedCount, selected).getPercent();
    }

    /**
     * {@return the clamped armor penetration fraction in {@code [0, 1]} at the given installed count}
     *
     * @param installedCount number of installed units
     * @param selected       selected penetration
     */
    public static double penetration(int installedCount, ArmorPenetration selected) {
        return clampedPenetrationPercent(installedCount, selected) / 100.0D;
    }

    /**
     * {@return the clamped blast radius in blocks at the given installed count}
     *
     * @param installedCount number of installed units
     * @param selected       selected radius
     */
    public static int clampedBlastRadius(int installedCount, BlastRadius selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampBlastRadius(installedCount, selected).getRadius();
    }

    /**
     * {@return the installed-count firing rate config, bounded to three options, default 680 RPM}
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<ShotInterval> shotIntervalConfig(int installedCount) {
        return ModuleEnumConfig.createBounded(KINETIC_SHOT_INTERVAL, ShotInterval.RPM_680, ShotInterval.VALUES.length);
    }

    /**
     * {@return the saved-data codec of {@link #shotIntervalConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<ShotInterval>> shotIntervalConfigCodec(int installedCount) {
        return ModuleEnumConfig.codec(ShotInterval.CODEC, ShotInterval.class, ShotInterval.VALUES.length);
    }

    /**
     * {@return the network codec of {@link #shotIntervalConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<ShotInterval>> shotIntervalConfigStreamCodec(int installedCount) {
        return ModuleEnumConfig.streamCodec(ShotInterval.STREAM_CODEC, ShotInterval.class, ShotInterval.VALUES.length);
    }

    /**
     * {@return the installed-count armor penetration config of a count, defaulting to the cap}
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<ArmorPenetration> armorPenetrationConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(KINETIC_ARMOR_PENETRATION, defaultArmorPenetration(count),
              selectablePenetrationCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #armorPenetrationConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<ArmorPenetration>> armorPenetrationConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(ArmorPenetration.CODEC, ArmorPenetration.class, selectablePenetrationCount(count));
    }

    /**
     * {@return the network codec of {@link #armorPenetrationConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<ArmorPenetration>> armorPenetrationConfigStreamCodec(
          int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(ArmorPenetration.STREAM_CODEC, ArmorPenetration.class,
              selectablePenetrationCount(count));
    }

    /**
     * {@return the installed-count blast radius config of a count, defaulting to the cap}
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<BlastRadius> blastRadiusConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(KINETIC_BLAST_RADIUS, defaultBlastRadius(count), selectableBlastRadiusCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #blastRadiusConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<BlastRadius>> blastRadiusConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(BlastRadius.CODEC, BlastRadius.class, selectableBlastRadiusCount(count));
    }

    /**
     * {@return the network codec of {@link #blastRadiusConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<BlastRadius>> blastRadiusConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(BlastRadius.STREAM_CODEC, BlastRadius.class, selectableBlastRadiusCount(count));
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Firing rates with exact fractional-tick intervals in units of 1/17 tick. All choices are available at every count.
     */
    public enum ShotInterval implements IHasTextComponent, StringRepresentable {
        RPM_240(240, 85),
        RPM_400(400, 51),
        RPM_680(680, 30);

        public static final ShotInterval[] VALUES = values();
        public static final Codec<ShotInterval> CODEC = StringRepresentable.fromEnum(ShotInterval::values);
        public static final IntFunction<ShotInterval> BY_ID = ByIdMap.continuous(ShotInterval::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, ShotInterval> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, ShotInterval::ordinal);

        private final String serializedName;
        private final int rpm;
        private final int intervalUnits;
        private final Component label;

        ShotInterval(int rpm, int intervalUnits) {
            this.serializedName = "rpm_" + rpm;
            this.rpm = rpm;
            this.intervalUnits = intervalUnits;
            this.label = Component.literal(Integer.toString(rpm));
        }

        /**
         * {@return the selected rounds per minute}
         */
        public int getRpm() {
            return rpm;
        }

        /**
         * {@return the exact interval in units of 1/17 tick}
         */
        public int getIntervalUnits() {
            return intervalUnits;
        }

        /**
         * {@return the interval rounded up to whole ticks; schedulers should use {@link #getIntervalUnits()}}
         */
        @Deprecated
        public int getTicks() {
            return (intervalUnits + 16) / 17;
        }

        /**
         * {@return the choice for a rounded current interval or an old 20/15/10 tick caller, default 680 RPM}
         *
         * @param ticks interval in ticks
         */
        @Deprecated
        public static ShotInterval byTicks(int ticks) {
            if (ticks == 20) {
                return RPM_240;
            } else if (ticks == 15) {
                return RPM_400;
            } else if (ticks == 10) {
                return RPM_680;
            }
            for (ShotInterval value : VALUES) {
                if (value.getTicks() == ticks) {
                    return value;
                }
            }
            return RPM_680;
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
     * Armor penetration choices in percent. The selected share only changes the armor reduction of this hit.
     */
    public enum ArmorPenetration implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        TWENTY_FIVE(25),
        FIFTY(50),
        SEVENTY_FIVE(75);

        public static final ArmorPenetration[] VALUES = values();
        public static final Codec<ArmorPenetration> CODEC = StringRepresentable.fromEnum(ArmorPenetration::values);
        public static final IntFunction<ArmorPenetration> BY_ID = ByIdMap.continuous(ArmorPenetration::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, ArmorPenetration> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID,
              ArmorPenetration::ordinal);

        private final String serializedName;
        private final int percent;
        private final Component label;

        ArmorPenetration(int percent) {
            this.serializedName = "percent_" + percent;
            this.percent = percent;
            this.label = Component.literal(percent + "%");
        }

        /**
         * {@return the armor penetration in percent}
         */
        public int getPercent() {
            return percent;
        }

        /**
         * {@return the armor penetration fraction in {@code [0, 1]}}
         */
        public double getFraction() {
            return percent / 100.0D;
        }

        /**
         * {@return the choice with the given percentage, or {@link #ZERO} when no choice has it}
         *
         * @param percent penetration in percent
         */
        public static ArmorPenetration byPercent(int percent) {
            for (ArmorPenetration value : VALUES) {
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
     * Explosive blast radius choices in blocks. Zero disables splash damage only.
     */
    public enum BlastRadius implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        TWO(2),
        THREE(3),
        FOUR(4);

        public static final BlastRadius[] VALUES = values();
        public static final Codec<BlastRadius> CODEC = StringRepresentable.fromEnum(BlastRadius::values);
        public static final IntFunction<BlastRadius> BY_ID = ByIdMap.continuous(BlastRadius::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, BlastRadius> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, BlastRadius::ordinal);

        private final String serializedName;
        private final int radius;
        private final Component label;

        BlastRadius(int radius) {
            this.serializedName = "blocks_" + radius;
            this.radius = radius;
            this.label = Component.literal(Integer.toString(radius));
        }

        /**
         * {@return the radius in blocks}
         */
        public int getRadius() {
            return radius;
        }

        /**
         * {@return the choice with the given radius, or {@link #ZERO} when no choice has it}
         *
         * @param radius radius in blocks
         */
        public static BlastRadius byRadius(int radius) {
            for (BlastRadius value : VALUES) {
                if (value.radius == radius) {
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
