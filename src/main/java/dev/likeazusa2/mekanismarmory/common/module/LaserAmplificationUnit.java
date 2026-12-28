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
 * Laser Amplification Unit: raises the direct damage of the rifle's built-in laser and radiation laser while the stacked
 * unit count allows it.
 *
 * <p>The selected bonus is the actual damage added to the base 12 damage laser: 0/4/8/12/16/24 by the options above, and
 * the installed count (1/2/3) bounds the selectable values to 0..4, 0..12 and 0..24 with the cap as default. The combat
 * pipeline prices a shot as {@code 50,000 J + 12,500 J * bonus} for the ordinary laser, and adds the same bonus damage and
 * surcharge to an otherwise independent radiation-beam quote. A zero bonus, a disabled unit or an absent unit leaves the
 * ordinary laser unchanged and preserves the base damage and dose of the radiation beam.
 *
 * <p>A missing config (an old save, or a unit registered before the tuning config existed) means the native default of the
 * current installed count. Native {@code Module} rebuilds this instance whenever the config list is replaced, so the next
 * shot observes a tweaker change; no value is cached anywhere.
 */
@ParametersAreNotNullByDefault
public class LaserAmplificationUnit implements ICustomModule<LaserAmplificationUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 3;

    /**
     * Native Module Tweaker config selecting the bonus laser damage. Installed-count bounded, default = cap.
     */
    public static final ResourceLocation LASER_BONUS_DAMAGE = MekanismArmory.id("laser_bonus_damage");

    /**
     * Damage of the built-in laser before any amplification.
     */
    public static final int BASE_LASER_DAMAGE = 12;

    /**
     * Energy of one built-in laser shot before any amplification.
     */
    public static final long BASE_LASER_ENERGY = 50_000L;

    /**
     * Energy added per selected bonus damage point.
     */
    public static final long ENERGY_PER_BONUS_DAMAGE = 12_500L;

    /**
     * Selectable bonus damage cap in HP for 1, 2 and 3 installed units.
     */
    private static final int[] MAX_BONUS_DAMAGE = {4, 12, 24};

    /**
     * Selection used when an installed count is invalid, i.e. outside {@code 1..}{@link #MAX_STACK_SIZE}.
     */
    private static final BonusDamage FALLBACK_DEFAULT = BonusDamage.ZERO;

    /**
     * Bonus damage selection bound to this installed module instance, already clamped to its count.
     */
    private final BonusDamage bonusDamage;

    /**
     * Creates the custom instance for a concrete installed module.
     *
     * @param module installed module whose current config supplies the bonus selection
     */
    public LaserAmplificationUnit(IModule<LaserAmplificationUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<BonusDamage> config = module.getConfig(LASER_BONUS_DAMAGE);
        this.bonusDamage = clampBonusDamage(installedCount, config == null ? defaultValue(installedCount) : config.get());
    }

    /**
     * Appends the installed-count bonus config after the native enabled switch.
     *
     * @param builder registry builder of this unit
     *
     * @return the same builder
     */
    public static ModuleData.ModuleDataBuilder<LaserAmplificationUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<LaserAmplificationUnit> builder) {
        return builder.addInstalledCountConfig(LaserAmplificationUnit::bonusDamageConfig,
              LaserAmplificationUnit::bonusDamageConfigCodec, LaserAmplificationUnit::bonusDamageConfigStreamCodec);
    }

    /**
     * {@return the loaded module whose installed count and selected bonus apply, clamped by that count}.
     *
     * @param module installed module, never {@code null}
     */
    public static BonusDamage selection(IModule<LaserAmplificationUnit> module) {
        ModuleConfig<BonusDamage> config = module.getConfig(LASER_BONUS_DAMAGE);
        int installedCount = module.getInstalledCount();
        return clampBonusDamage(installedCount, config == null ? defaultValue(installedCount) : config.get());
    }

    /**
     * Clamps a bonus selection to the cap of an installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected bonus
     *
     * @return clamped selection; the cap for a missing selection, {@link #FALLBACK_DEFAULT} for an invalid count
     */
    public static BonusDamage clampBonusDamage(int installedCount, BonusDamage selected) {
        int cap = maximumBonusDamage(installedCount);
        if (cap < 0) {
            return FALLBACK_DEFAULT;
        }
        if (selected == null || selected.getDamage() > cap) {
            return BonusDamage.byDamage(cap);
        }
        return selected;
    }

    /**
     * {@return the selected bonus damage bound to this instance, already clamped to its installed count}
     */
    public BonusDamage getBonusDamage() {
        return bonusDamage;
    }

    /**
     * {@return the bonus damage this instance adds at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredBonusDamage(int installedCount) {
        return clampedBonusDamage(installedCount, bonusDamage);
    }

    /**
     * {@return the base laser damage plus the configured bonus at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredLaserDamage(int installedCount) {
        return laserDamage(installedCount, bonusDamage);
    }

    /**
     * {@return the energy of one shot at the configured bonus of the given installed count}
     *
     * @param installedCount number of installed units
     */
    public long getConfiguredEnergyCost(int installedCount) {
        return energyCost(installedCount, bonusDamage);
    }

    /**
     * {@return the largest bonus damage an installed count may select, or {@code -1} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static int maximumBonusDamage(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return -1;
        }
        return MAX_BONUS_DAMAGE[installedCount - 1];
    }

    /**
     * {@return the default bonus of an installed count, which is its cap, or {@link #FALLBACK_DEFAULT} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static BonusDamage defaultValue(int installedCount) {
        int cap = maximumBonusDamage(installedCount);
        return cap < 0 ? FALLBACK_DEFAULT : BonusDamage.byDamage(cap);
    }

    /**
     * {@return the number of selectable options of an installed count, used as the native bounded size}
     *
     * @param installedCount number of installed units
     */
    public static int selectableCount(int installedCount) {
        int cap = maximumBonusDamage(installedCount);
        if (cap < 0) {
            return BonusDamage.VALUES.length;
        }
        int choices = 0;
        for (BonusDamage value : BonusDamage.VALUES) {
            if (value.getDamage() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the clamped bonus damage at the given installed count}
     *
     * @param installedCount number of installed units
     * @param selected       selected bonus
     */
    public static int clampedBonusDamage(int installedCount, BonusDamage selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampBonusDamage(installedCount, selected).getDamage();
    }

    /**
     * {@return the base laser damage plus the clamped selected bonus}
     *
     * @param installedCount number of installed units
     * @param selected       selected bonus
     */
    public static int laserDamage(int installedCount, BonusDamage selected) {
        return BASE_LASER_DAMAGE + clampedBonusDamage(installedCount, selected);
    }

    /**
     * {@return the shot energy of the clamped selected bonus}
     *
     * @param installedCount number of installed units
     * @param selected       selected bonus
     */
    public static long energyCost(int installedCount, BonusDamage selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        return BASE_LASER_ENERGY + ENERGY_PER_BONUS_DAMAGE * clampedBonusDamage(installedCount, selected);
    }

    /**
     * {@return the installed-count bonus config of a count, defaulting to the cap and bounded to its options}
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<BonusDamage> bonusDamageConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(LASER_BONUS_DAMAGE, defaultValue(count), selectableCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #bonusDamageConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<BonusDamage>> bonusDamageConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(BonusDamage.CODEC, BonusDamage.class, selectableCount(count));
    }

    /**
     * {@return the network codec of {@link #bonusDamageConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<BonusDamage>> bonusDamageConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(BonusDamage.STREAM_CODEC, BonusDamage.class, selectableCount(count));
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Bonus laser damage choices in HP. The stable serialized names are {@code damage_<n>} and the label is the plain
     * number, because the translated config name already carries the unit.
     */
    public enum BonusDamage implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        FOUR(4),
        EIGHT(8),
        TWELVE(12),
        SIXTEEN(16),
        TWENTY_FOUR(24);

        public static final BonusDamage[] VALUES = values();
        public static final Codec<BonusDamage> CODEC = StringRepresentable.fromEnum(BonusDamage::values);
        public static final IntFunction<BonusDamage> BY_ID = ByIdMap.continuous(BonusDamage::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, BonusDamage> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, BonusDamage::ordinal);

        private final String serializedName;
        private final int damage;
        private final Component label;

        BonusDamage(int damage) {
            this.serializedName = "damage_" + damage;
            this.damage = damage;
            this.label = Component.literal(Integer.toString(damage));
        }

        /**
         * {@return the bonus damage in HP}
         */
        public int getDamage() {
            return damage;
        }

        /**
         * {@return the choice with the given bonus damage, or {@link #ZERO} when no choice has it}
         *
         * @param damage bonus damage in HP
         */
        public static BonusDamage byDamage(int damage) {
            for (BonusDamage value : VALUES) {
                if (value.damage == damage) {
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
