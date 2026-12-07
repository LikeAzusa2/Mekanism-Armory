package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import java.math.BigDecimal;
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
 * Chain Fission Unit: after a number of fully charged primary melee hits on the same target, detonates a spherical fission
 * shock centred on that target.
 *
 * <p>The installed unit count selects the whole discrete shape of the effect: 4, 3 and 1 required hits, a maximum radius of
 * 4, 6 and 8 blocks, and a maximum blast that removes 6%, 9% and 12% of each victim's shared combat baseline maximum health.
 * The native module tweaker configs select the requested blast damage percentage and the requested blast radius. Both
 * requested values are absolute values that are bounded by the installed count: one unit can request at most 6% and four
 * blocks, two units 9% and six blocks, three units 12% and eight blocks. The selected value is the actual effect. The damage
 * control is sparse (0%, 3%, 6%, 9%, 12%) so every selectable label stays short enough for the fixed native enum track; the
 * radius control keeps its original four choices. Neither selection can ever exceed the strength the installed count
 * allows, because the bounded config and the runtime clamp both cap it. The required hit count is still a pure function of
 * the installed count.
 *
 * <p>The price of one detonation is
 * {@code ceil(damageRatio * (baseCost + 4000 * totalTierRawDamage))}, where {@code damageRatio} is the selected damage
 * fraction divided by the default fraction of the installed count and {@code totalTierRawDamage} is the sum of the
 * default-tier planned damage of every candidate. At the default selection {@code damageRatio} is exactly one, so the price
 * is exactly the historical price. The selected damage ratio is applied exactly once to the complete price; it is never
 * applied to an already normalized dynamic part a second time. Selecting a 0% blast damage neither advances the streak, nor
 * detonates, nor charges.
 *
 * <p>Every value here is a pure function of the installed count, the configured controls and the victims' baselines. The
 * hit counter, the payment and the native damage live in {@link dev.likeazusa2.mekanismarmory.common.combat.ChainFissionCombat}.
 *
 * <p>Three native boolean target filters are appended after the enabled switch, the damage selection and the radius
 * selection, in the order hostile, neutral, friendly, with the exact config names of the Quantum Judgment Unit
 * ({@code target_hostile}, {@code target_neutral}, {@code target_friendly}) and the same defaults (enabled, disabled,
 * disabled). The filters do not select who may start or advance a streak - that stays a fully charged primary melee hit of
 * any legal target - they only select which entities of the blast sphere are real fission victims, the struck centre
 * included. An excluded category is dropped before its baseline is read, so it neither takes blast damage nor adds to the
 * planned damage that the price is derived from. Turning all three filters off therefore leaves no fission victim at all:
 * no streak advance, no detonation and no fee. The native legality rules of the blast - the attacker itself, its own and
 * allied pets, teammates, creative, spectator, invulnerable players and the server PvP switch - stay hard requirements and
 * are never widened by enabling a category, exactly as in the Quantum Judgment Unit. Appending the filters after the
 * existing entries keeps every previously saved position intact; a save that predates them receives their native defaults.
 */
@ParametersAreNotNullByDefault
public class ChainFissionUnit implements ICustomModule<ChainFissionUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 3;

    /**
     * Native Module Tweaker config selecting the requested blast damage percentage. This is an installed-count config, so the
     * sparse selectable values grow with the installed count: 0%, 3%, 6% for one unit, 0%..9% for two and 0%..12% for three.
     */
    public static final ResourceLocation FISSION_DAMAGE = MekanismArmory.id("fission_damage");

    /**
     * Native Module Tweaker config selecting the requested blast radius. This is an installed-count config, so the selectable
     * values are two and four blocks for one unit, two to six for two units and two to eight for three units.
     */
    public static final ResourceLocation BLAST_RADIUS = MekanismArmory.id("blast_radius");

    /**
     * Native Module Tweaker config enabling hostile fission victims. The category is the one of
     * {@link dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat#classify(net.minecraft.world.entity.LivingEntity)}, so a
     * hostile victim is an enemy or monster creature that is neither a player nor a neutral mob.
     */
    public static final ResourceLocation TARGET_HOSTILE = MekanismArmory.id("target_hostile");

    /**
     * Native Module Tweaker config enabling neutral fission victims: players and neutral mobs.
     */
    public static final ResourceLocation TARGET_NEUTRAL = MekanismArmory.id("target_neutral");

    /**
     * Native Module Tweaker config enabling friendly fission victims: every other living entity.
     */
    public static final ResourceLocation TARGET_FRIENDLY = MekanismArmory.id("target_friendly");

    /**
     * Default of {@link #TARGET_HOSTILE}: hostile entities are fission victims.
     */
    public static final boolean TARGET_HOSTILE_DEFAULT = true;

    /**
     * Default of {@link #TARGET_NEUTRAL}: neutral entities are not fission victims.
     */
    public static final boolean TARGET_NEUTRAL_DEFAULT = false;

    /**
     * Default of {@link #TARGET_FRIENDLY}: friendly entities are not fission victims.
     */
    public static final boolean TARGET_FRIENDLY_DEFAULT = false;

    /**
     * How long one unfinished hit streak survives, in ticks from its most recent counted hit. A streak that ran out restarts
     * from one; the duration is not a per-target cooldown and is never extended by disabling, a 0% blast damage selection
     * or a failed payment, because those do not count as hits at all.
     */
    public static final int DURATION_TICKS = 200;

    /**
     * Fixed energy price of one detonation by 1, 2 and 3 installed units at the default full tier, before the per damage
     * share.
     */
    private static final long[] BASE_ENERGY_COST = {1_000_000L, 2_000_000L, 4_000_000L};

    /**
     * Energy paid for every point of planned blast damage at the default full tier.
     */
    public static final long ENERGY_PER_DAMAGE = 4_000L;

    /**
     * Tolerance subtracted before rounding the price up.
     *
     * <p>The planned damage is a sum of binary floating point products (for example {@code 100 * 0.06} evaluates to
     * {@code 6.000000000000001}), so an exact integer price such as 262000 J can arrive as {@code 262000.00000000006}.
     * Rounding that value up without a tolerance would overcharge by one Joule on most hits. The tolerance is far smaller
     * than any legitimate fraction of a Joule (the price is at least 250000 J for every non-zero selection), so a real
     * fractional price is still rounded up correctly.
     */
    public static final double PRICE_TOLERANCE = 1.0E-6D;

    /**
     * Fully charged primary hits required to detonate, for 1, 2 and 3 installed units. Only the full tier changed its
     * historical value from two to one; the lower tiers keep four and three.
     */
    private static final int[] HITS_REQUIRED = {4, 3, 1};

    /**
     * Maximum blast radius, in blocks, for 1, 2 and 3 installed units. Also the default of the radius control.
     */
    private static final double[] RADIUS = {4.0D, 6.0D, 8.0D};

    /**
     * Default blast damage fraction for 1, 2 and 3 installed units at the default full tier. Also the installed-count cap.
     */
    private static final double[] DAMAGE_FRACTION = {0.06D, 0.09D, 0.12D};

    /**
     * Requested blast damage selection bound to the installed module instance, already clamped to the installed count.
     */
    private final FissionDamage fissionDamage;

    /**
     * Requested blast radius selection bound to the installed module instance, already clamped to the installed count.
     */
    private final BlastRadius blastRadius;

    /**
     * Whether hostile entities are fission victims, bound to this installed module instance.
     */
    private final boolean targetsHostile;

    /**
     * Whether neutral entities are fission victims, bound to this installed module instance.
     */
    private final boolean targetsNeutral;

    /**
     * Whether friendly entities are fission victims, bound to this installed module instance.
     */
    private final boolean targetsFriendly;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced, which keeps the bound controls in sync
     * with the native module tweaker without a shared static cache.
     *
     * @param module installed module whose current config supplies blast damage, blast radius and the three target filters
     */
    public ChainFissionUnit(IModule<ChainFissionUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<FissionDamage> damageConfig = module.getConfig(FISSION_DAMAGE);
        //A missing config means the native default of this installed count, never the one-unit default
        this.fissionDamage = clampFissionDamage(installedCount,
              damageConfig == null ? defaultFissionDamage(installedCount) : damageConfig.get());
        ModuleConfig<BlastRadius> radiusConfig = module.getConfig(BLAST_RADIUS);
        this.blastRadius = clampBlastRadius(installedCount,
              radiusConfig == null ? defaultBlastRadius(installedCount) : radiusConfig.get());
        this.targetsHostile = booleanDefault(module.getConfig(TARGET_HOSTILE), TARGET_HOSTILE_DEFAULT);
        this.targetsNeutral = booleanDefault(module.getConfig(TARGET_NEUTRAL), TARGET_NEUTRAL_DEFAULT);
        this.targetsFriendly = booleanDefault(module.getConfig(TARGET_FRIENDLY), TARGET_FRIENDLY_DEFAULT);
    }

    /**
     * Reads one boolean config with its native default. A missing config can only occur before native defaults are applied,
     * which is exactly the default the native registration uses.
     */
    private static boolean booleanDefault(ModuleConfig<Boolean> config, boolean defaultValue) {
        return config == null ? defaultValue : config.get();
    }

    /**
     * Adds only the unit-specific native controls after the existing enabled config. The registry owner calls this so the
     * positional config list of an existing save keeps its old entries: the damage selection, the radius selection and then
     * the three target filters, in that order.
     *
     * @param builder registry builder of this unit
     *
     * @return the same builder, for chaining
     */
    public static ModuleData.ModuleDataBuilder<ChainFissionUnit> addTuningConfigs(ModuleData.ModuleDataBuilder<ChainFissionUnit> builder) {
        return builder
              .addInstalledCountConfig(ChainFissionUnit::fissionDamageConfig, ChainFissionUnit::fissionDamageConfigCodec,
                    ChainFissionUnit::fissionDamageConfigStreamCodec)
              .addInstalledCountConfig(ChainFissionUnit::blastRadiusConfig, ChainFissionUnit::blastRadiusConfigCodec,
                    ChainFissionUnit::blastRadiusConfigStreamCodec)
              .addConfig(ModuleBooleanConfig.create(TARGET_HOSTILE, TARGET_HOSTILE_DEFAULT))
              .addConfig(ModuleBooleanConfig.create(TARGET_NEUTRAL, TARGET_NEUTRAL_DEFAULT))
              .addConfig(ModuleBooleanConfig.create(TARGET_FRIENDLY, TARGET_FRIENDLY_DEFAULT));
    }

    /**
     * {@return the installed-count blast damage config of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<FissionDamage> fissionDamageConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(FISSION_DAMAGE, defaultFissionDamage(count), fissionDamageChoiceCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #fissionDamageConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<FissionDamage>> fissionDamageConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(FissionDamage.CODEC, FissionDamage.class, fissionDamageChoiceCount(count));
    }

    /**
     * {@return the network codec of {@link #fissionDamageConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<FissionDamage>> fissionDamageConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(FissionDamage.STREAM_CODEC, FissionDamage.class, fissionDamageChoiceCount(count));
    }

    /**
     * {@return the installed-count blast radius config of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<BlastRadius> blastRadiusConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(BLAST_RADIUS, defaultBlastRadius(count), blastRadiusChoiceCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #blastRadiusConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<BlastRadius>> blastRadiusConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(BlastRadius.CODEC, BlastRadius.class, blastRadiusChoiceCount(count));
    }

    /**
     * {@return the network codec of {@link #blastRadiusConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<BlastRadius>> blastRadiusConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(BlastRadius.STREAM_CODEC, BlastRadius.class, blastRadiusChoiceCount(count));
    }

    /**
     * {@return the blast damage selection bound to this installed module instance, already clamped for the installed count}
     */
    public FissionDamage getFissionDamage() {
        return fissionDamage;
    }

    /**
     * {@return the blast radius selection bound to this installed module instance, already clamped for the installed count}
     */
    public BlastRadius getBlastRadius() {
        return blastRadius;
    }

    /**
     * {@return whether hostile entities are fission victims of this installed module instance}
     */
    public boolean targetsHostile() {
        return targetsHostile;
    }

    /**
     * {@return whether neutral entities are fission victims of this installed module instance}
     */
    public boolean targetsNeutral() {
        return targetsNeutral;
    }

    /**
     * {@return whether friendly entities are fission victims of this installed module instance}
     */
    public boolean targetsFriendly() {
        return targetsFriendly;
    }

    /**
     * {@return whether this installed unit has at least one enabled target category, so it can have a fission victim at
     * all}
     *
     * <p>With every category switched off the blast has no legal recipient, so the unit neither advances a streak nor
     * detonates nor charges - independently of its damage, radius and hit controls.
     */
    public boolean hasAnyTargetCategory() {
        return targetsHostile || targetsNeutral || targetsFriendly;
    }

    /**
     * {@return the configured required hit count of this installed unit for the given installed count}
     *
     * @param installedCount number of installed units
     */
    public int getConfiguredHitsRequired(int installedCount) {
        return hitsRequired(installedCount);
    }

    /**
     * {@return the configured blast radius of this installed unit for the given installed count}
     *
     * @param installedCount number of installed units
     */
    public double getConfiguredRadius(int installedCount) {
        return clampedRadius(installedCount, blastRadius);
    }

    /**
     * {@return the configured blast damage fraction of this installed unit for the given installed count}
     *
     * @param installedCount number of installed units
     */
    public double getConfiguredDamageFraction(int installedCount) {
        return clampedDamage(installedCount, fissionDamage).getFraction();
    }

    /**
     * {@return the configured blast damage against one victim, using the damage control configured on this module instance}
     *
     * @param initialMaxHealth victim's shared combat baseline maximum health
     * @param installedCount   number of installed units
     */
    public double getConfiguredRawDamage(double initialMaxHealth, int installedCount) {
        return configuredRawDamage(initialMaxHealth, installedCount, fissionDamage);
    }

    /**
     * {@return the actual blast damage against one victim, using every control configured on this module instance}
     *
     * @param initialMaxHealth victim's shared combat baseline maximum health
     * @param installedCount   number of installed units
     */
    public double getConfiguredDamage(double initialMaxHealth, int installedCount) {
        return configuredRawDamage(initialMaxHealth, installedCount, fissionDamage);
    }

    /**
     * {@return the whole price of one detonation, using every control configured on this module instance}
     *
     * @param installedCount      number of installed units
     * @param totalRawDamage      sum of the configured <em>unscaled</em> planned damage of every candidate
     */
    public long getConfiguredEnergyCost(int installedCount, double totalRawDamage) {
        double ratio = damageRatio(installedCount, clampedDamage(installedCount, fissionDamage));
        double tierRawDamage = ratio > 0.0D ? totalRawDamage / ratio : 0.0D;
        return getConfiguredEnergyCost(installedCount, totalRawDamage, tierRawDamage);
    }

    /**
     * {@return the whole price of one detonation from the selected and default-tier raw damage sums}.
     *
     * @param installedCount       number of installed units
     * @param totalRawDamage       sum of the configured <em>unscaled</em> planned damage of every candidate
     * @param totalTierRawDamage   sum of the default-tier <em>unscaled</em> planned damage of every candidate
     */
    public long getConfiguredEnergyCost(int installedCount, double totalRawDamage, double totalTierRawDamage) {
        return configuredEnergyCost(installedCount, totalRawDamage, totalTierRawDamage, fissionDamage);
    }

    /**
     * Gets the number of fully charged primary hits required to detonate: four, three and one for one, two and three
     * installed units. The count is a pure function of the installed count; no control changes it.
     *
     * @param installedCount number of installed units
     *
     * @return required hits, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static int hitsRequired(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return HITS_REQUIRED[installedCount - 1];
    }

    /**
     * Gets the maximum/default blast radius at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return radius in blocks, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double radius(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return RADIUS[installedCount - 1];
    }

    /**
     * Gets the default/maximum blast damage fraction at the full tier. The fraction is the actual damage fraction the
     * selected control requests.
     *
     * @param installedCount number of installed units
     *
     * @return fraction of a victim's baseline maximum health, or {@code 0} if the count is outside
     * {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double damageFraction(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return DAMAGE_FRACTION[installedCount - 1];
    }

    /**
     * Gets the fixed energy price of one detonation at the default full tier, before the per damage share.
     *
     * @param installedCount number of installed units
     *
     * @return price in Joules, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static long baseEnergyCost(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        return BASE_ENERGY_COST[installedCount - 1];
    }

    /**
     * Gets the default-tier planned blast damage against one victim. This is the historical value the dynamic part of the
     * price is derived from.
     *
     * @param initialMaxHealth victim's shared combat baseline maximum health
     * @param installedCount   number of installed units
     *
     * @return raw planned damage, never negative
     */
    public static double rawDamage(double initialMaxHealth, int installedCount) {
        if (!Double.isFinite(initialMaxHealth) || initialMaxHealth <= 0.0D) {
            return 0.0D;
        }
        return initialMaxHealth * damageFraction(installedCount);
    }

    /**
     * {@return the number of selectable blast damage values of an installed count}.
     *
     * <p>The count is derived from the numeric cap rather than from the enum position, so deleting intermediate constants can
     * never desynchronize the bounded config size from the actual selectable values.
     *
     * @param installedCount number of installed units
     */
    public static int fissionDamageChoiceCount(int installedCount) {
        int cap = (int) Math.round(damageFraction(clampCount(installedCount)) * 10_000.0D);
        int choices = 0;
        for (FissionDamage value : FissionDamage.VALUES) {
            if (value.getBasisPoints() <= cap) {
                choices++;
            }
        }
        return Math.max(1, choices);
    }

    /**
     * {@return the number of selectable blast radii of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static int blastRadiusChoiceCount(int installedCount) {
        return defaultBlastRadius(clampCount(installedCount)).ordinal() + 1;
    }

    /**
     * {@return the default blast damage selection of an installed count, which is also its upper bound}.
     *
     * @param installedCount number of installed units
     */
    public static FissionDamage defaultFissionDamage(int installedCount) {
        return switch (clampCount(installedCount)) {
            case 1 -> FissionDamage.SIX;
            case 2 -> FissionDamage.NINE;
            default -> FissionDamage.TWELVE;
        };
    }

    /**
     * {@return the default blast radius selection of an installed count, which is also its upper bound}.
     *
     * @param installedCount number of installed units
     */
    public static BlastRadius defaultBlastRadius(int installedCount) {
        return switch (clampCount(installedCount)) {
            case 1 -> BlastRadius.FOUR;
            case 2 -> BlastRadius.SIX;
            default -> BlastRadius.EIGHT;
        };
    }

    /**
     * Clamps a damage selection so a stale or downgraded selection can never exceed the installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected damage
     *
     * @return clamped selection, never above the count's default/maximum
     */
    public static FissionDamage clampFissionDamage(int installedCount, FissionDamage selected) {
        FissionDamage maximum = defaultFissionDamage(installedCount);
        int cap = (int) Math.round(damageFraction(clampCount(installedCount)) * 10_000.0D);
        if (selected == null || selected.getBasisPoints() > cap) {
            return maximum;
        }
        return selected;
    }

    /**
     * Clamps a radius selection so a stale or downgraded selection can never exceed the installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected radius
     *
     * @return clamped selection, never above the count's default/maximum
     */
    public static BlastRadius clampBlastRadius(int installedCount, BlastRadius selected) {
        BlastRadius maximum = defaultBlastRadius(installedCount);
        if (selected == null || selected.ordinal() > maximum.ordinal()) {
            return maximum;
        }
        return selected;
    }

    /**
     * {@return the clamped radius in blocks of one selection for an installed count}.
     *
     * @param installedCount number of installed units
     * @param selected       selected radius
     */
    public static double clampedRadius(int installedCount, BlastRadius selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return clampBlastRadius(installedCount, selected).getRadius();
    }

    /**
     * {@return the clamped blast damage selection of an installed count}.
     *
     * @param installedCount number of installed units
     * @param selected       selected damage
     */
    public static FissionDamage clampedDamage(int installedCount, FissionDamage selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return FissionDamage.ZERO;
        }
        return clampFissionDamage(installedCount, selected);
    }

    private static double configuredRawDamage(double initialMaxHealth, int installedCount, FissionDamage selected) {
        if (!Double.isFinite(initialMaxHealth) || initialMaxHealth <= 0.0D) {
            return 0.0D;
        }
        return initialMaxHealth * clampedDamage(installedCount, selected).getFraction();
    }

    private static long configuredEnergyCost(int installedCount, double totalRawDamage, double totalTierRawDamage,
          FissionDamage selected) {
        long base = baseEnergyCost(installedCount);
        FissionDamage clamped = clampedDamage(installedCount, selected);
        double ratio = damageRatio(installedCount, clamped);
        if (base <= 0L || !(ratio > 0.0D) || !Double.isFinite(totalRawDamage) || totalRawDamage <= 0.0D
              || !Double.isFinite(totalTierRawDamage) || totalTierRawDamage <= 0.0D) {
            return 0L;
        }
        //The literal contract: damageRatio * (base + 4000 * totalTierRawDamage). At the default selection the ratio is
        //exactly one, so this reproduces the historical price bit for bit.
        double unscaled = base + ENERGY_PER_DAMAGE * totalTierRawDamage;
        double scaled = unscaled * ratio;
        if (!Double.isFinite(scaled) || scaled <= 0.0D) {
            return 0L;
        }
        return Math.max(1L, (long) Math.ceil(scaled - PRICE_TOLERANCE));
    }

    private static double damageRatio(int installedCount, FissionDamage selected) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        int tierBasisPoints = (int) Math.round(damageFraction(installedCount) * 10_000.0D);
        int selectedBasisPoints = selected.getBasisPoints();
        return tierBasisPoints == 0 ? 0.0D : (double) selectedBasisPoints / tierBasisPoints;
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Native Module Tweaker choices for the blast damage percentage. The values are sparse absolute percentages, not generic
     * tiers, and each installed count only exposes the prefix up to its default/maximum. The labels are deliberately short
     * numeric strings without any translated words, because the fixed native enum track only has room for a few characters.
     */
    public enum FissionDamage implements IHasTextComponent, StringRepresentable {
        ZERO(0),
        THREE(300),
        SIX(600),
        NINE(900),
        TWELVE(1_200);

        public static final FissionDamage[] VALUES = values();
        public static final Codec<FissionDamage> CODEC = StringRepresentable.fromEnum(FissionDamage::values);
        public static final IntFunction<FissionDamage> BY_ID = ByIdMap.continuous(FissionDamage::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, FissionDamage> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, FissionDamage::ordinal);

        private final String serializedName;
        private final int basisPoints;
        private final Component label;

        FissionDamage(int basisPoints) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.basisPoints = basisPoints;
            this.label = Component.literal(formatPercent(basisPoints));
        }

        /**
         * {@return the damage in basis points of one percent, where 100 basis points is 1%}
         */
        public int getBasisPoints() {
            return basisPoints;
        }

        /**
         * {@return the damage percentage, for example 1.5 for 1.5%}
         */
        public double getPercent() {
            return basisPoints / 100.0D;
        }

        /**
         * {@return the damage fraction of a victim's baseline maximum health, for example 0.015}
         */
        public double getFraction() {
            return basisPoints / 10_000.0D;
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
     * Native Module Tweaker choices for the blast radius in blocks. Each installed count only exposes the prefix up to its
     * default/maximum radius. The unit itself lives in the translated option name, so the label is only the short number.
     */
    public enum BlastRadius implements IHasTextComponent, StringRepresentable {
        TWO(2),
        FOUR(4),
        SIX(6),
        EIGHT(8);

        public static final BlastRadius[] VALUES = values();
        public static final Codec<BlastRadius> CODEC = StringRepresentable.fromEnum(BlastRadius::values);
        public static final IntFunction<BlastRadius> BY_ID = ByIdMap.continuous(BlastRadius::ordinal, VALUES,
              ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, BlastRadius> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, BlastRadius::ordinal);

        private final String serializedName;
        private final int radius;
        private final Component label;

        BlastRadius(int radius) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.radius = radius;
            this.label = Component.literal(Integer.toString(radius));
        }

        /**
         * {@return the radius in blocks}
         */
        public int getRadius() {
            return radius;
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

    private static String formatPercent(int basisPoints) {
        if (basisPoints % 100 == 0) {
            return basisPoints / 100 + "%";
        }
        return BigDecimal.valueOf(basisPoints / 100.0D).stripTrailingZeros().toPlainString() + "%";
    }
}
