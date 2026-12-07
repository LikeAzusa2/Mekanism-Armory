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
 * Atomic Disintegration Unit: adds armor-piercing damage to fully charged primary melee hits made with the Atomic Edge.
 *
 * <p>The combat pipeline consumes {@link #getConfiguredBonusDamage(int)} and {@link #getConfiguredEnergyCost(int)}; the
 * installed unit count sets the base tier while the native module tweaker config selects the absolute bonus damage. The
 * configured selection is bound immutably when Mekanism constructs the custom instance for a concrete installed module,
 * and native {@code Module} rebuilds that instance whenever a config is replaced, so the next attack observes a tweaker
 * change without any static cache. This class intentionally holds no ticking or event behavior of its own.
 *
 * <p>The native {@link #BONUS_DAMAGE} enum config selects the absolute bonus damage this hit requests. Its sparse choices
 * ({@code 0, 4, 8, 16, 24, 32}) are bounded by the installed count (up to 8/16/24/32 damage for 1/2/3/4 units) and default
 * to the existing maximum of that count, so a default weapon still adds exactly the old tier bonus and costs exactly the old
 * tier energy. Every historical tier maximum and the retained values keep their serialized names. The selectable subset is
 * derived by scanning the numeric cap rather than by assuming a fixed step or an ordinal-to-value mapping. The selected
 * value is re-clamped at runtime, so a downgrade or a stale config can never exceed the installed strength. The selected
 * value is the actual bonus, and the energy is {@code ceil(base * selected / maximum)}: the base is the old full-power tier
 * cost, so the default selection reproduces it exactly and a smaller selection lowers the price proportionally without
 * truncating a fractional share. A zero selection has no effect and no cost.
 */
@ParametersAreNotNullByDefault
public class AtomicDisintegrationUnit implements ICustomModule<AtomicDisintegrationUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 4;

    /**
     * Native Module Tweaker config selecting the absolute armor-piercing bonus damage. The selectable values are bounded by
     * the installed count and default to that count's existing maximum.
     */
    public static final ResourceLocation BONUS_DAMAGE = MekanismArmory.id("bonus_damage");

    /**
     * Bonus armor-piercing damage contributed by 1, 2, 3 and 4 installed units at the default full tier.
     */
    private static final int[] BONUS_DAMAGE_CAP = {8, 16, 24, 32};

    /**
     * Bonus damage selection bound to the installed module instance this custom module was created for, already clamped to
     * the cap of the installed count.
     */
    private final BonusDamage bonusDamage;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced, which keeps the bound configs in sync
     * with the native module tweaker without a shared static cache.
     *
     * @param module installed module whose current configs supply the requested bonus damage
     */
    public AtomicDisintegrationUnit(IModule<AtomicDisintegrationUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<BonusDamage> damageConfig = module.getConfig(BONUS_DAMAGE);
        //A missing config means the native default of this installed count, never the one-unit default.
        this.bonusDamage = clampBonusDamage(installedCount,
              damageConfig == null ? defaultBonusDamage(installedCount) : damageConfig.get());
    }

    /**
     * {@return the bonus damage selection bound to this installed module instance, already clamped for the installed count}
     */
    public BonusDamage getBonusDamage() {
        return bonusDamage;
    }

    /**
     * Gets the armor-piercing bonus damage this installed unit contributes for the given installed count, using the
     * selected absolute value configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return bonus damage
     */
    public int getConfiguredBonusDamage(int installedCount) {
        return bonusDamage(installedCount, bonusDamage);
    }

    /**
     * Gets the energy cost of a successful hit for the given installed count, using the selected absolute value configured
     * on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules
     */
    public long getConfiguredEnergyCost(int installedCount) {
        return energyCost(installedCount, bonusDamage);
    }

    /**
     * Gets the armor-piercing bonus damage for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return bonus damage, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static int bonusDamage(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return BONUS_DAMAGE_CAP[installedCount - 1];
    }

    /**
     * Gets the energy cost of a successful hit for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static long energyCost(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return ENERGY_COST[installedCount - 1];
    }

    /**
     * Gets the armor-piercing bonus damage for the given installed unit count and absolute selection.
     *
     * @param installedCount number of installed units
     * @param selected       selected absolute bonus damage
     *
     * @return bonus damage, or {@code 0} if the count is invalid or the selection is zero
     */
    public static int bonusDamage(int installedCount, BonusDamage selected) {
        return clampedBonusDamage(installedCount, selected);
    }

    /**
     * Gets the energy cost of a successful hit for the given installed unit count and absolute selection.
     *
     * <p>The default selection is the maximum of the count, which keeps every existing tier energy exactly unchanged. A
     * smaller selection scales the energy proportionally as {@code ceil(base * selected / maximum)}, so a fractional
     * proportional price is never truncated below the exact share.
     *
     * @param installedCount number of installed units
     * @param selected       selected absolute bonus damage
     *
     * @return energy cost in Joules, or {@code 0} if the count is invalid or the selection is zero
     */
    public static long energyCost(int installedCount, BonusDamage selected) {
        int maximum = maximumBonusDamage(installedCount);
        if (maximum <= 0) {
            return 0L;
        }
        int chosen = clampedBonusDamage(installedCount, selected);
        return Math.ceilDiv(energyCost(installedCount) * chosen, (long) maximum);
    }

    /**
     * {@return the maximum selectable bonus damage of an installed count, which is also its default}.
     *
     * @param installedCount number of installed units
     */
    public static int maximumBonusDamage(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return BONUS_DAMAGE_CAP[installedCount - 1];
    }

    /**
     * {@return the default absolute bonus damage selection of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static BonusDamage defaultBonusDamage(int installedCount) {
        int maximum = maximumBonusDamage(installedCount);
        return maximum <= 0 ? BonusDamage.DAMAGE_0 : BonusDamage.byDamage(maximum);
    }

    /**
     * {@return the number of selectable bonus damage values of an installed count, used as the bounded enum config size}.
     *
     * <p>The count is derived by scanning the retained numeric choices against the installed cap, so the sparse list needs no
     * fixed step and the strongest selectable value is always the historical tier maximum.
     *
     * @param installedCount number of installed units
     */
    public static int selectableBonusDamageCount(int installedCount) {
        int maximum = maximumBonusDamage(installedCount);
        if (maximum <= 0) {
            return 1;
        }
        int count = 0;
        for (BonusDamage value : BonusDamage.VALUES) {
            if (value.getDamage() <= maximum) {
                count++;
            }
        }
        return count;
    }

    /**
     * Clamps a bonus damage selection to the cap of the given installed count, so a downgraded weapon or a stale config can
     * never exceed the installed strength.
     *
     * @param installedCount number of installed units
     * @param selected       selected bonus damage
     *
     * @return clamped selection, or {@link BonusDamage#DAMAGE_0} for an invalid count or a missing selection
     */
    public static BonusDamage clampBonusDamage(int installedCount, BonusDamage selected) {
        int maximum = maximumBonusDamage(installedCount);
        if (maximum <= 0 || selected == null) {
            return BonusDamage.DAMAGE_0;
        }
        return BonusDamage.byDamage(Math.min(selected.getDamage(), maximum));
    }

    /**
     * {@return the selected bonus damage clamped for the given installed count, or {@code 0} for an invalid count}.
     *
     * @param installedCount number of installed units
     * @param selected       selected bonus damage
     */
    public static int clampedBonusDamage(int installedCount, BonusDamage selected) {
        return clampBonusDamage(installedCount, selected).getDamage();
    }

    /**
     * Adds the native tuning configs of this unit to the given registry builder. Main appends these after the existing
     * configs, so the native saved config order of older weapons stays intact.
     *
     * @param builder registry builder of this module
     *
     * @return the given builder
     */
    public static ModuleData.ModuleDataBuilder<AtomicDisintegrationUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<AtomicDisintegrationUnit> builder) {
        return builder.addInstalledCountConfig(
              AtomicDisintegrationUnit::bonusDamageConfig,
              AtomicDisintegrationUnit::bonusDamageConfigCodec,
              AtomicDisintegrationUnit::bonusDamageConfigStreamCodec);
    }

    /**
     * {@return the installed-count bonus damage config of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<BonusDamage> bonusDamageConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(BONUS_DAMAGE, defaultBonusDamage(count), selectableBonusDamageCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #bonusDamageConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<BonusDamage>> bonusDamageConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(BonusDamage.CODEC, BonusDamage.class, selectableBonusDamageCount(count));
    }

    /**
     * {@return the network codec of {@link #bonusDamageConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<BonusDamage>> bonusDamageConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(BonusDamage.STREAM_CODEC, BonusDamage.class, selectableBonusDamageCount(count));
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Base energy cost per installed count at the full old tier effect.
     */
    private static final long[] ENERGY_COST = {100_000L, 200_000L, 400_000L, 800_000L};

    /**
     * Native Module Tweaker choices for the absolute bonus damage. The values are concrete damage numbers, and the selectable
     * subset is bounded by the installed count. Intermediate values are deliberately omitted so every choice fits the native
     * {@code GuiModuleScreen} enum toggle, while the retained values keep their historical serialized names and every old tier
     * maximum (8/16/24/32) stays selectable and default.
     */
    public enum BonusDamage implements IHasTextComponent, StringRepresentable {
        DAMAGE_0(0),
        DAMAGE_4(4),
        DAMAGE_8(8),
        DAMAGE_16(16),
        DAMAGE_24(24),
        DAMAGE_32(32);

        public static final BonusDamage[] VALUES = values();
        public static final Codec<BonusDamage> CODEC = StringRepresentable.fromEnum(BonusDamage::values);
        public static final IntFunction<BonusDamage> BY_ID = ByIdMap.continuous(BonusDamage::ordinal, VALUES, ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, BonusDamage> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, BonusDamage::ordinal);

        private final String serializedName;
        private final int damage;
        private final Component label;

        BonusDamage(int damage) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.damage = damage;
            this.label = Component.literal(Integer.toString(damage));
        }

        /**
         * {@return the absolute bonus damage this choice requests}
         */
        public int getDamage() {
            return damage;
        }

        /**
         * {@return the choice with the given absolute damage value}.
         *
         * @param damage requested damage
         */
        public static BonusDamage byDamage(int damage) {
            for (BonusDamage value : VALUES) {
                if (value.damage == damage) {
                    return value;
                }
            }
            return DAMAGE_0;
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
