package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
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
 * Chemical Spraying Unit: turns the rifle's acid mode into a short stream of sulfuric acid that damages the first target
 * and corrodes its armor.
 *
 * <p>The existing installed-count bounded enum configs retain their saved positions after the enabled switch:
 * <ul>
 *     <li>{@link #ACID_SHOT_DAMAGE}: a 0/2/4/6/8 HP ten-tick contact budget, displayed as 0/4/8/12/16 HP/s;
 *     cap 4/6/8 budget HP for 1/2/3 units, default = cap.</li>
 *     <li>{@link #ACID_ARMOR_REDUCTION}: 0/2/4/6 armor points for 60 ticks, cap 2/4/6, default = cap. A hit refreshes the
 *     strongest corrosion instead of stacking, and the transient modifier is removed on expiry, death and unload.</li>
 *     <li>{@link #ACID_SPRAY_RANGE}: 4/6/8/10/12 blocks, cap 8/10/12, default = cap.</li>
 *     <li>{@link #ACID_BURN_ENABLED}: independent acid burn switch, default enabled.</li>
 *     <li>{@link #ACID_BURN_DAMAGE_PER_SECOND}: 0/1/2/3/4 HP/s, caps and defaults 2/3/4.</li>
 * </ul>
 *
 * <p>Contact damage, corrosion and burn are independent. All effective values at zero makes the unit inert and free.
 * Each two-tick pulse shares one bill with {@code ratio = max(damage / capDamage, armor / capArmor, enabledBurn / capBurn)}
 * and {@code ceil(baseTenTickCost * ratio / 5)}: defaults are 2,000/4,000/8,000 J and 2/4/8 mB for 1/2/3 units.
 * Disabled burn contributes zero without erasing its selection. Corrosion lasts 60 ticks. Combat owns application; this class
 * only describes the configured numbers.
 *
 * <p>A missing config means the native default of the current installed count. Native {@code Module} rebuilds this instance
 * whenever the config list is replaced, so the next shot observes a tweaker change without a cache.
 */
@ParametersAreNotNullByDefault
public class ChemicalSprayingUnit implements ICustomModule<ChemicalSprayingUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 3;

    /**
     * Native Module Tweaker config selecting the direct acid damage. Installed-count bounded, default = cap.
     */
    public static final ResourceLocation ACID_SHOT_DAMAGE = MekanismArmory.id("acid_shot_damage");

    /**
     * Native Module Tweaker config selecting the corrosion armor reduction. Installed-count bounded, default = cap.
     */
    public static final ResourceLocation ACID_ARMOR_REDUCTION = MekanismArmory.id("acid_armor_reduction");

    /**
     * Native Module Tweaker config selecting the spray range. Installed-count bounded, default = cap.
     */
    public static final ResourceLocation ACID_SPRAY_RANGE = MekanismArmory.id("acid_spray_range");

    /** Independent acid burn controls appended after the three established settings. */
    public static final ResourceLocation ACID_BURN_ENABLED = MekanismArmory.id("acid_burn_enabled");
    public static final ResourceLocation ACID_BURN_DAMAGE_PER_SECOND = MekanismArmory.id("acid_burn_damage_per_second");

    /**
     * Ticks between two acid shots.
     */
    public static final int SHOT_INTERVAL_TICKS = 2;

    /**
     * How long one corrosion lasts, in ticks from the most recent applied hit.
     */
    public static final int CORROSION_DURATION_TICKS = 60;

    /**
     * Ten-tick energy budget for 1, 2 and 3 installed units at the default full tier.
     */
    private static final long[] BASE_ENERGY_COST = {10_000L, 20_000L, 40_000L};

    /**
     * Ten-tick sulfuric acid budget in mB for 1, 2 and 3 installed units at the default full tier.
     */
    private static final int[] BASE_ACID_COST = {10, 20, 40};

    /**
     * Selectable damage cap in HP for 1, 2 and 3 installed units.
     */
    private static final int[] MAX_DAMAGE = {4, 6, 8};

    /**
     * Selectable armor reduction cap in armor points for 1, 2 and 3 installed units.
     */
    private static final int[] MAX_ARMOR_REDUCTION = {2, 4, 6};

    /**
     * Selectable range cap in blocks for 1, 2 and 3 installed units.
     */
    private static final int[] MAX_RANGE = {8, 10, 12};
    private static final int[] MAX_BURN_DAMAGE = {2, 3, 4};

    /**
     * Selection used when an installed count is invalid, i.e. outside {@code 1..}{@link #MAX_STACK_SIZE}.
     */
    private static final ShotDamage FALLBACK_DAMAGE = ShotDamage.ZERO;
    private static final ArmorReduction FALLBACK_ARMOR = ArmorReduction.ZERO;
    private static final SprayRange FALLBACK_RANGE = SprayRange.FOUR;

    /**
     * Direct damage selection bound to this installed module instance, already clamped to its count.
     */
    private final ShotDamage shotDamage;

    /**
     * Armor reduction selection bound to this installed module instance, already clamped to its count.
     */
    private final ArmorReduction armorReduction;

    /**
     * Spray range selection bound to this installed module instance, already clamped to its count.
     */
    private final SprayRange sprayRange;
    private final boolean burnEnabled;
    private final BurnDamagePerSecond burnDamagePerSecond;

    /**
     * Creates the custom instance for a concrete installed module.
     *
     * @param module installed module whose current configs supply the tunables
     */
    public ChemicalSprayingUnit(IModule<ChemicalSprayingUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<ShotDamage> damageConfig = module.getConfig(ACID_SHOT_DAMAGE);
        this.shotDamage = clampShotDamage(installedCount,
              damageConfig == null ? defaultShotDamage(installedCount) : damageConfig.get());
        ModuleConfig<ArmorReduction> armorConfig = module.getConfig(ACID_ARMOR_REDUCTION);
        this.armorReduction = clampArmorReduction(installedCount,
              armorConfig == null ? defaultArmorReduction(installedCount) : armorConfig.get());
        ModuleConfig<SprayRange> rangeConfig = module.getConfig(ACID_SPRAY_RANGE);
        this.sprayRange = clampSprayRange(installedCount,
              rangeConfig == null ? defaultSprayRange(installedCount) : rangeConfig.get());
        this.burnEnabled = burnEnabled(module);
        this.burnDamagePerSecond = burnSelection(module);
    }

    /**
     * Preserves damage, armor reduction and range positions, then appends burn enabled and burn damage.
     *
     * @param builder registry builder of this unit
     *
     * @return the same builder
     */
    public static ModuleData.ModuleDataBuilder<ChemicalSprayingUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<ChemicalSprayingUnit> builder) {
        return builder
              .addInstalledCountConfig(ChemicalSprayingUnit::shotDamageConfig, ChemicalSprayingUnit::shotDamageConfigCodec,
                    ChemicalSprayingUnit::shotDamageConfigStreamCodec)
              .addInstalledCountConfig(ChemicalSprayingUnit::armorReductionConfig,
                    ChemicalSprayingUnit::armorReductionConfigCodec, ChemicalSprayingUnit::armorReductionConfigStreamCodec)
              .addInstalledCountConfig(ChemicalSprayingUnit::sprayRangeConfig, ChemicalSprayingUnit::sprayRangeConfigCodec,
                    ChemicalSprayingUnit::sprayRangeConfigStreamCodec)
              .addConfig(ModuleBooleanConfig.create(ACID_BURN_ENABLED, true))
              .addInstalledCountConfig(ChemicalSprayingUnit::burnDamageConfig, ChemicalSprayingUnit::burnDamageConfigCodec,
                    ChemicalSprayingUnit::burnDamageConfigStreamCodec);
    }

    /** {@return the current native burn switch, default enabled for a missing appended config} */
    public static boolean burnEnabled(IModule<ChemicalSprayingUnit> module) {
        ModuleConfig<Boolean> config = module.getConfig(ACID_BURN_ENABLED);
        return config == null || config.get();
    }

    /** {@return the burn selection, clamped to the current installed-count cap} */
    public static BurnDamagePerSecond burnSelection(IModule<ChemicalSprayingUnit> module) {
        ModuleConfig<BurnDamagePerSecond> config = module.getConfig(ACID_BURN_DAMAGE_PER_SECOND);
        return clampBurnDamage(module.getInstalledCount(), config == null ? null : config.get());
    }

    /** {@return the selected burn HP/s; the independent switch is exposed by {@link #burnEnabled(IModule)}} */
    public static int configuredBurnDamage(IModule<ChemicalSprayingUnit> module) {
        return burnSelection(module).getDamage();
    }

    public static int maximumBurnDamage(int installedCount) {
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? -1 : MAX_BURN_DAMAGE[installedCount - 1];
    }

    public static BurnDamagePerSecond defaultBurnDamage(int installedCount) {
        int cap = maximumBurnDamage(installedCount);
        return cap < 0 ? BurnDamagePerSecond.ZERO : BurnDamagePerSecond.byDamage(cap);
    }

    public static BurnDamagePerSecond clampBurnDamage(int installedCount, BurnDamagePerSecond selected) {
        int cap = maximumBurnDamage(installedCount);
        if (cap < 0) {
            return BurnDamagePerSecond.ZERO;
        }
        return selected == null || selected.getDamage() > cap ? defaultBurnDamage(installedCount) : selected;
    }

    public boolean isBurnEnabled() {
        return burnEnabled;
    }

    public BurnDamagePerSecond getBurnDamagePerSecond() {
        return burnDamagePerSecond;
    }

    /**
     * {@return the loaded module's damage selection, clamped by its installed count}.
     *
     * @param module installed module, never {@code null}
     */
    public static ShotDamage damageSelection(IModule<ChemicalSprayingUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<ShotDamage> config = module.getConfig(ACID_SHOT_DAMAGE);
        return clampShotDamage(installedCount, config == null ? defaultShotDamage(installedCount) : config.get());
    }

    /**
     * {@return the loaded module's armor reduction selection, clamped by its installed count}.
     *
     * @param module installed module, never {@code null}
     */
    public static ArmorReduction armorSelection(IModule<ChemicalSprayingUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<ArmorReduction> config = module.getConfig(ACID_ARMOR_REDUCTION);
        return clampArmorReduction(installedCount, config == null ? defaultArmorReduction(installedCount) : config.get());
    }

    /**
     * {@return the loaded module's range selection, clamped by its installed count}.
     *
     * @param module installed module, never {@code null}
     */
    public static SprayRange rangeSelection(IModule<ChemicalSprayingUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<SprayRange> config = module.getConfig(ACID_SPRAY_RANGE);
        return clampSprayRange(installedCount, config == null ? defaultSprayRange(installedCount) : config.get());
    }

    /**
     * {@return the loaded module's extension count, or {@code 0} for an invalid count}
     *
     * @param module installed module, never {@code null}
     */
    public static int tier(IModule<ChemicalSprayingUnit> module) {
        int installedCount = module.getInstalledCount();
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0 : installedCount;
    }

    /**
     * {@return the loaded module's configured direct damage in HP}
     *
     * @param module installed module, never {@code null}
     */
    public static int configuredDamage(IModule<ChemicalSprayingUnit> module) {
        return clampedDamage(module.getInstalledCount(), damageSelection(module));
    }

    /**
     * {@return the loaded module's configured armor reduction in armor points}
     *
     * @param module installed module, never {@code null}
     */
    public static int configuredArmorReduction(IModule<ChemicalSprayingUnit> module) {
        return clampedArmorReduction(module.getInstalledCount(), armorSelection(module));
    }

    /**
     * {@return the loaded module's configured spray range in blocks}
     *
     * @param module installed module, never {@code null}
     */
    public static int configuredRange(IModule<ChemicalSprayingUnit> module) {
        return clampedRange(module.getInstalledCount(), rangeSelection(module));
    }

    /**
     * Clamps a damage selection to the cap of an installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected damage
     *
     * @return clamped selection; the cap for a missing selection, {@link #FALLBACK_DAMAGE} for an invalid count
     */
    public static ShotDamage clampShotDamage(int installedCount, ShotDamage selected) {
        int cap = maximumDamage(installedCount);
        if (cap < 0) {
            return FALLBACK_DAMAGE;
        }
        if (selected == null || selected.getDamage() > cap) {
            return ShotDamage.byDamage(cap);
        }
        return selected;
    }

    /**
     * Clamps an armor reduction selection to the cap of an installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected armor reduction
     *
     * @return clamped selection; the cap for a missing selection, {@link #FALLBACK_ARMOR} for an invalid count
     */
    public static ArmorReduction clampArmorReduction(int installedCount, ArmorReduction selected) {
        int cap = maximumArmorReduction(installedCount);
        if (cap < 0) {
            return FALLBACK_ARMOR;
        }
        if (selected == null || selected.getArmorPoints() > cap) {
            return ArmorReduction.byArmorPoints(cap);
        }
        return selected;
    }

    /**
     * Clamps a range selection to the cap of an installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected range
     *
     * @return clamped selection; the cap for a missing selection, {@link #FALLBACK_RANGE} for an invalid count
     */
    public static SprayRange clampSprayRange(int installedCount, SprayRange selected) {
        int cap = maximumRange(installedCount);
        if (cap < 0) {
            return FALLBACK_RANGE;
        }
        if (selected == null || selected.getBlocks() > cap) {
            return SprayRange.byBlocks(cap);
        }
        return selected;
    }

    /**
     * {@return the damage selection bound to this instance, already clamped to its count}
     */
    public ShotDamage getShotDamage() {
        return shotDamage;
    }

    /**
     * {@return the armor reduction selection bound to this instance, already clamped to its count}
     */
    public ArmorReduction getArmorReduction() {
        return armorReduction;
    }

    /**
     * {@return the range selection bound to this instance, already clamped to its count}
     */
    public SprayRange getSprayRange() {
        return sprayRange;
    }

    /**
     * {@return the configured ten-tick contact damage budget in HP at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredDamage(int installedCount) {
        return clampedDamage(installedCount, shotDamage);
    }

    /**
     * {@return the configured armor reduction in armor points at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredArmorReduction(int installedCount) {
        return clampedArmorReduction(installedCount, armorReduction);
    }

    /**
     * {@return the configured spray range in blocks at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredRange(int installedCount) {
        return clampedRange(installedCount, sprayRange);
    }

    /**
     * {@return the configured shot energy in Joules at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public long getConfiguredEnergyCost(int installedCount) {
        return pulseEnergyCost(installedCount, shotDamage, armorReduction, burnEnabled, burnDamagePerSecond.getDamage());
    }

    /**
     * {@return the configured sulfuric acid in mB at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredAcidCost(int installedCount) {
        return pulseAcidCost(installedCount, shotDamage, armorReduction, burnEnabled, burnDamagePerSecond.getDamage());
    }

    /**
     * {@return whether at least one sub-effect is positive at the given installed count}
     *
     * @param installedCount number of installed units
     */
    public boolean hasConfiguredEffect(int installedCount) {
        return effectRatio(installedCount, shotDamage, armorReduction, burnEnabled, burnDamagePerSecond.getDamage()) > 0;
    }

    /**
     * {@return the largest direct damage in HP an installed count may select, or {@code -1} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static int maximumDamage(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return -1;
        }
        return MAX_DAMAGE[installedCount - 1];
    }

    /**
     * {@return the largest armor reduction in armor points an installed count may select, or {@code -1} for an invalid
     * count}
     *
     * @param installedCount number of installed units
     */
    public static int maximumArmorReduction(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return -1;
        }
        return MAX_ARMOR_REDUCTION[installedCount - 1];
    }

    /**
     * {@return the largest spray range in blocks an installed count may select, or {@code -1} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static int maximumRange(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return -1;
        }
        return MAX_RANGE[installedCount - 1];
    }

    /**
     * {@return the default damage of an installed count, which is its cap, or {@link #FALLBACK_DAMAGE} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static ShotDamage defaultShotDamage(int installedCount) {
        int cap = maximumDamage(installedCount);
        return cap < 0 ? FALLBACK_DAMAGE : ShotDamage.byDamage(cap);
    }

    /**
     * {@return the default armor reduction of an installed count, which is its cap, or {@link #FALLBACK_ARMOR} for an
     * invalid count}
     *
     * @param installedCount number of installed units
     */
    public static ArmorReduction defaultArmorReduction(int installedCount) {
        int cap = maximumArmorReduction(installedCount);
        return cap < 0 ? FALLBACK_ARMOR : ArmorReduction.byArmorPoints(cap);
    }

    /**
     * {@return the default range of an installed count, which is its cap, or {@link #FALLBACK_RANGE} for an invalid count}
     *
     * @param installedCount number of installed units
     */
    public static SprayRange defaultSprayRange(int installedCount) {
        int cap = maximumRange(installedCount);
        return cap < 0 ? FALLBACK_RANGE : SprayRange.byBlocks(cap);
    }

    /**
     * {@return the number of selectable damage options of an installed count}
     *
     * @param installedCount number of installed units
     */
    public static int selectableDamageCount(int installedCount) {
        int cap = maximumDamage(installedCount);
        if (cap < 0) {
            return ShotDamage.VALUES.length;
        }
        int choices = 0;
        for (ShotDamage value : ShotDamage.VALUES) {
            if (value.getDamage() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the number of selectable armor reduction options of an installed count}
     *
     * @param installedCount number of installed units
     */
    public static int selectableArmorReductionCount(int installedCount) {
        int cap = maximumArmorReduction(installedCount);
        if (cap < 0) {
            return ArmorReduction.VALUES.length;
        }
        int choices = 0;
        for (ArmorReduction value : ArmorReduction.VALUES) {
            if (value.getArmorPoints() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the number of selectable range options of an installed count}
     *
     * @param installedCount number of installed units
     */
    public static int selectableRangeCount(int installedCount) {
        int cap = maximumRange(installedCount);
        if (cap < 0) {
            return SprayRange.VALUES.length;
        }
        int choices = 0;
        for (SprayRange value : SprayRange.VALUES) {
            if (value.getBlocks() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the clamped direct damage in HP at the given installed count}
     *
     * @param installedCount number of installed units
     * @param selected       selected damage
     */
    public static int clampedDamage(int installedCount, ShotDamage selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampShotDamage(installedCount, selected).getDamage();
    }

    /**
     * {@return the clamped armor reduction in armor points at the given installed count}
     *
     * @param installedCount number of installed units
     * @param selected       selected armor reduction
     */
    public static int clampedArmorReduction(int installedCount, ArmorReduction selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampArmorReduction(installedCount, selected).getArmorPoints();
    }

    /**
     * {@return the clamped spray range in blocks at the given installed count}
     *
     * @param installedCount number of installed units
     * @param selected       selected range
     */
    public static int clampedRange(int installedCount, SprayRange selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return clampSprayRange(installedCount, selected).getBlocks();
    }

    /**
     * {@return whether at least one sub-effect is positive at the given installed count}
     *
     * @param installedCount number of installed units
     * @param damage         selected damage
     * @param armor          selected armor reduction
     */
    public static boolean hasEffect(int installedCount, ShotDamage damage, ArmorReduction armor) {
        return clampedDamage(installedCount, damage) > 0 || clampedArmorReduction(installedCount, armor) > 0;
    }

    /**
     * {@return the selected effect ratio in {@code [0, 1]} against the caps of the installed count}.
     *
     * <p>This is the documented shared normalization: the larger of the normalized damage and the normalized armor
     * reduction, so the two independent sub-effects never pay twice and never let a zero sub-effect block the other.
     *
     * @param installedCount number of installed units
     * @param damage         selected damage
     * @param armor          selected armor reduction
     */
    public static double effectRatio(int installedCount, ShotDamage damage, ArmorReduction armor) {
        return effectRatio(installedCount, damage, armor, false, 0);
    }

    /**
     * {@return max(contact/capContact, armor/capArmor, effectiveBurn/capBurn), bounded to [0, 1]}
     * The range does not affect price. Disabled burn and zero burn each contribute zero independently.
     */
    public static double effectRatio(int installedCount, ShotDamage damage, ArmorReduction armor, boolean burnEnabled,
          int burnDps) {
        int damageCap = maximumDamage(installedCount);
        int armorCap = maximumArmorReduction(installedCount);
        int burnCap = maximumBurnDamage(installedCount);
        if (damageCap <= 0 || armorCap <= 0 || burnCap <= 0) {
            return 0.0D;
        }
        double damageRatio = (double) clampedDamage(installedCount, damage) / damageCap;
        double armorRatio = (double) clampedArmorReduction(installedCount, armor) / armorCap;
        double burnRatio = burnEnabled ? (double) Math.clamp(burnDps, 0, burnCap) / burnCap : 0.0D;
        return Math.min(1.0D, Math.max(Math.max(damageRatio, armorRatio), burnRatio));
    }

    /** {@return the two-tick pulse energy, ceil(ten-tick tier cost * maximum independent effect ratio / 5)} */
    public static long pulseEnergyCost(int installedCount, ShotDamage damage, ArmorReduction armor, boolean burnEnabled,
          int burnDps) {
        return scaledBase(baseEnergyCost(installedCount),
              effectRatio(installedCount, damage, armor, burnEnabled, burnDps) / 5.0D);
    }

    /** {@return the two-tick pulse acid in mB, ceil(ten-tick tier cost * maximum independent effect ratio / 5)} */
    public static int pulseAcidCost(int installedCount, ShotDamage damage, ArmorReduction armor, boolean burnEnabled,
          int burnDps) {
        return (int) scaledBase(baseAcidCost(installedCount),
              effectRatio(installedCount, damage, armor, burnEnabled, burnDps) / 5.0D);
    }

    /**
     * {@return the legacy ten-tick contact/corrosion budget, excluding burn; use {@link #pulseEnergyCost} for firing}
     *
     * @param installedCount number of installed units
     * @param damage         selected damage
     * @param armor          selected armor reduction
     */
    public static long energyCost(int installedCount, ShotDamage damage, ArmorReduction armor) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        return scaledBase(BASE_ENERGY_COST[installedCount - 1], effectRatio(installedCount, damage, armor));
    }

    /**
     * {@return the legacy ten-tick contact/corrosion acid budget, excluding burn; use {@link #pulseAcidCost} for firing}
     *
     * @param installedCount number of installed units
     * @param damage         selected damage
     * @param armor          selected armor reduction
     */
    public static int acidCost(int installedCount, ShotDamage damage, ArmorReduction armor) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return (int) scaledBase(BASE_ACID_COST[installedCount - 1], effectRatio(installedCount, damage, armor));
    }

    /**
     * {@return the ten-tick tier base energy budget}
     *
     * @param installedCount number of installed units
     */
    public static long baseEnergyCost(int installedCount) {
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0L : BASE_ENERGY_COST[installedCount - 1];
    }

    /**
     * {@return the ten-tick tier base sulfuric acid budget}
     *
     * @param installedCount number of installed units
     */
    public static int baseAcidCost(int installedCount) {
        return installedCount < 1 || installedCount > MAX_STACK_SIZE ? 0 : BASE_ACID_COST[installedCount - 1];
    }

    private static long scaledBase(long base, double ratio) {
        if (base <= 0L || !(ratio > 0.0D)) {
            return 0L;
        }
        double scaled = base * Math.min(1.0D, ratio);
        if (!Double.isFinite(scaled) || scaled <= 0.0D) {
            return 0L;
        }
        //Rounded up to whole energy/acid units, with at least one unit for any positive ratio. The ratios are ordinary
        //quotients such as 4/6 or 2/6 and are therefore not always exact binary fractions, so no epsilon is applied: a
        //tolerance would silently drop a legitimately required unit instead of rounding it up.
        return Math.max(1L, (long) Math.ceil(scaled));
    }

    /**
     * {@return the installed-count damage config of a count, defaulting to the cap}
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<ShotDamage> shotDamageConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(ACID_SHOT_DAMAGE, defaultShotDamage(count), selectableDamageCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #shotDamageConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<ShotDamage>> shotDamageConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(ShotDamage.CODEC, ShotDamage.class, selectableDamageCount(count));
    }

    /**
     * {@return the network codec of {@link #shotDamageConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<ShotDamage>> shotDamageConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(ShotDamage.STREAM_CODEC, ShotDamage.class, selectableDamageCount(count));
    }

    /**
     * {@return the installed-count armor reduction config of a count, defaulting to the cap}
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<ArmorReduction> armorReductionConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(ACID_ARMOR_REDUCTION, defaultArmorReduction(count),
              selectableArmorReductionCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #armorReductionConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<ArmorReduction>> armorReductionConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(ArmorReduction.CODEC, ArmorReduction.class, selectableArmorReductionCount(count));
    }

    /**
     * {@return the network codec of {@link #armorReductionConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<ArmorReduction>> armorReductionConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(ArmorReduction.STREAM_CODEC, ArmorReduction.class,
              selectableArmorReductionCount(count));
    }

    /**
     * {@return the installed-count spray range config of a count, defaulting to the cap}
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<SprayRange> sprayRangeConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(ACID_SPRAY_RANGE, defaultSprayRange(count), selectableRangeCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #sprayRangeConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<SprayRange>> sprayRangeConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(SprayRange.CODEC, SprayRange.class, selectableRangeCount(count));
    }

    /**
     * {@return the network codec of {@link #sprayRangeConfig(int)}}
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<SprayRange>> sprayRangeConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(SprayRange.STREAM_CODEC, SprayRange.class, selectableRangeCount(count));
    }

    public static int selectableBurnDamageCount(int installedCount) {
        return maximumBurnDamage(clampCount(installedCount)) + 1;
    }

    public static ModuleEnumConfig<BurnDamagePerSecond> burnDamageConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(ACID_BURN_DAMAGE_PER_SECOND, defaultBurnDamage(count),
              selectableBurnDamageCount(count));
    }

    public static Codec<ModuleEnumConfig<BurnDamagePerSecond>> burnDamageConfigCodec(int installedCount) {
        return ModuleEnumConfig.codec(BurnDamagePerSecond.CODEC, BurnDamagePerSecond.class,
              selectableBurnDamageCount(installedCount));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<BurnDamagePerSecond>> burnDamageConfigStreamCodec(int installedCount) {
        return ModuleEnumConfig.streamCodec(BurnDamagePerSecond.STREAM_CODEC, BurnDamagePerSecond.class,
              selectableBurnDamageCount(installedCount));
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Saved contact budgets per ten ticks, displayed as twice that value in HP/s. Saved names and values are unchanged.
     */
    public enum ShotDamage implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        TWO(2),
        FOUR(4),
        SIX(6),
        EIGHT(8);

        public static final ShotDamage[] VALUES = values();
        public static final Codec<ShotDamage> CODEC = StringRepresentable.fromEnum(ShotDamage::values);
        public static final IntFunction<ShotDamage> BY_ID = ByIdMap.continuous(ShotDamage::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, ShotDamage> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, ShotDamage::ordinal);

        private final String serializedName;
        private final int damage;
        private final Component label;

        ShotDamage(int damage) {
            this.serializedName = "damage_" + damage;
            this.damage = damage;
            this.label = Component.literal(Integer.toString(damage * 2));
        }

        /**
         * {@return the saved ten-tick contact damage budget in HP}
         */
        public int getDamage() {
            return damage;
        }

        /**
         * {@return the choice with the given damage, or {@link #ZERO} when no choice has it}
         *
         * @param damage ten-tick contact damage budget in HP
         */
        public static ShotDamage byDamage(int damage) {
            for (ShotDamage value : VALUES) {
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

    /** Acid burn HP per second, independently bounded by installed count. */
    public enum BurnDamagePerSecond implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        ONE(1),
        TWO(2),
        THREE(3),
        FOUR(4);

        public static final BurnDamagePerSecond[] VALUES = values();
        public static final Codec<BurnDamagePerSecond> CODEC = StringRepresentable.fromEnum(BurnDamagePerSecond::values);
        public static final IntFunction<BurnDamagePerSecond> BY_ID = ByIdMap.continuous(BurnDamagePerSecond::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, BurnDamagePerSecond> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID,
              BurnDamagePerSecond::ordinal);

        private final int damage;
        private final Component label;

        BurnDamagePerSecond(int damage) {
            this.damage = damage;
            this.label = Component.literal(Integer.toString(damage));
        }

        public int getDamage() {
            return damage;
        }

        public static BurnDamagePerSecond byDamage(int damage) {
            for (BurnDamagePerSecond value : VALUES) {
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
            return "burn_" + damage;
        }
    }

    /**
     * Corrosion armor reduction choices in armor points. The effect is transient and lasts {@link #CORROSION_DURATION_TICKS}
     * ticks from the most recent applied hit.
     */
    public enum ArmorReduction implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        TWO(2),
        FOUR(4),
        SIX(6);

        public static final ArmorReduction[] VALUES = values();
        public static final Codec<ArmorReduction> CODEC = StringRepresentable.fromEnum(ArmorReduction::values);
        public static final IntFunction<ArmorReduction> BY_ID = ByIdMap.continuous(ArmorReduction::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, ArmorReduction> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID,
              ArmorReduction::ordinal);

        private final String serializedName;
        private final int armorPoints;
        private final Component label;

        ArmorReduction(int armorPoints) {
            this.serializedName = "armor_" + armorPoints;
            this.armorPoints = armorPoints;
            this.label = Component.literal(Integer.toString(armorPoints));
        }

        /**
         * {@return the armor reduction in armor points}
         */
        public int getArmorPoints() {
            return armorPoints;
        }

        /**
         * {@return the choice with the given armor points, or {@link #ZERO} when no choice has it}
         *
         * @param armorPoints armor points
         */
        public static ArmorReduction byArmorPoints(int armorPoints) {
            for (ArmorReduction value : VALUES) {
                if (value.armorPoints == armorPoints) {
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
     * Spray range choices in blocks.
     */
    public enum SprayRange implements IHasTextComponent, StringRepresentable {
        FOUR(4),
        SIX(6),
        EIGHT(8),
        TEN(10),
        TWELVE(12);

        public static final SprayRange[] VALUES = values();
        public static final Codec<SprayRange> CODEC = StringRepresentable.fromEnum(SprayRange::values);
        public static final IntFunction<SprayRange> BY_ID = ByIdMap.continuous(SprayRange::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, SprayRange> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, SprayRange::ordinal);

        private final String serializedName;
        private final int blocks;
        private final Component label;

        SprayRange(int blocks) {
            this.serializedName = "blocks_" + blocks;
            this.blocks = blocks;
            this.label = Component.literal(Integer.toString(blocks));
        }

        /**
         * {@return the range in blocks}
         */
        public int getBlocks() {
            return blocks;
        }

        /**
         * {@return the choice with the given range, or {@link #FOUR} when no choice has it}
         *
         * @param blocks range in blocks
         */
        public static SprayRange byBlocks(int blocks) {
            for (SprayRange value : VALUES) {
                if (value.blocks == blocks) {
                    return value;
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
    }
}
