package dev.likeazusa2.mekanismarmory.common.omega.module;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.EquipmentSlot;

/**
 * Native Module Tweaker configuration of the eight Omega suit units.
 *
 * <p>The enabled switch is the first native config of every unit and defaults to enabled. No unit is {@code noDisable()} and
 * there is no generic output-power or effect-multiplier config: every numeric control below is the absolute effect selected
 * by the wearer, with its unit written in the config title. A unit itself performs no work in this class; the defense and
 * ability code consumes {@link #number(String)} and {@link #flag(String)} from the immutable custom instance of an installed
 * module.
 *
 * <p>Every installed-count numeric control is a bounded {@link ModuleEnumConfig} whose selectable prefix grows with the
 * installed count. The enum order is the serialized order, so the prefixes are stable. Independent effects include an
 * explicit zero tier where the contract needs one: the Event Horizon shield capacity starts with OFF so the shield pool can be
 * switched off while the damage cap stays active, the Event Horizon damage cap starts with OFF, and isolation, resistance,
 * recoil, fold, transfer, aim-assist range, aim-assist cone and aim-assist speed each have an OFF/zero tier before their
 * positive values. A zero assist range or cone disables target selection while recoil stays independent. The Tactical Analysis
 * scan range is the exact fixed set 16/32/64 with a 32 default, and the Resonant Feed reserve is the exact fixed set
 * 0/16M/64M/128M with a 64M default.
 *
 * <p>Saved and network codecs are strict. The native saved enum codec validates the selectable prefix on read; the wrapper
 * here additionally validates writes. The native enum stream codec does not validate a decoded ordinal by itself, so this
 * class builds an ordinal codec that rejects negative, huge and above-prefix values on both decode and encode instead of
 * silently clamping or defaulting them. The existing Armory bounded-config mixin preserves the count prefix across
 * {@code with(TYPE)} and {@code with(int)}, which is what makes native packet updates validate through
 * {@code storedConfig.with}.
 */
@ParametersAreNotNullByDefault
public class OmegaModule implements ICustomModule<OmegaModule> {

    public static final ResourceLocation SHIELD_CAPACITY = id("shield_capacity");
    public static final ResourceLocation DAMAGE_CAP = id("damage_cap");
    public static final ResourceLocation ISOLATION_PERCENT = id("isolation_percent");
    public static final ResourceLocation PHASE_ARMOR = id("phase_armor");
    public static final ResourceLocation PHASE_MAGIC = id("phase_magic");
    public static final ResourceLocation PHASE_DIRECT = id("phase_direct");
    public static final ResourceLocation PHASE_MAX_HEALTH = id("phase_max_health");
    public static final ResourceLocation ANCHOR_DIRECT = id("anchor_direct");
    public static final ResourceLocation ANCHOR_REMOVAL = id("anchor_removal");
    public static final ResourceLocation ANCHOR_COMMAND = id("anchor_command");
    public static final ResourceLocation RESISTANCE_PERCENT = id("resistance_percent");
    public static final ResourceLocation LOCK_PULL = id("lock_pull");
    public static final ResourceLocation FOLD_RANGE = id("fold_range");
    public static final ResourceLocation SCAN_RANGE = id("scan_range");
    public static final ResourceLocation TARGET_HOSTILE = id("target_hostile");
    public static final ResourceLocation TARGET_NEUTRAL = id("target_neutral");
    public static final ResourceLocation TARGET_FRIENDLY = id("target_friendly");
    public static final ResourceLocation TARGET_PLAYERS = id("target_players");
    public static final ResourceLocation RECOIL_PERCENT = id("recoil_percent");
    public static final ResourceLocation ASSIST_RANGE = id("assist_range");
    public static final ResourceLocation ASSIST_CONE = id("assist_cone");
    public static final ResourceLocation ASSIST_SPEED = id("assist_speed");
    public static final ResourceLocation AIM_ASSIST = id("aim_assist");
    public static final ResourceLocation TRANSFER_RATE = id("transfer_rate");
    public static final ResourceLocation RESERVE_ENERGY = id("reserve_energy");
    public static final ResourceLocation FEED_MAINHAND = id("feed_mainhand");
    public static final ResourceLocation FEED_OFFHAND = id("feed_offhand");

    /**
     * Event Horizon activation prices by the selected damage cap. The selected tier, not merely the installed count, chooses
     * the full prepaid price.
     */
    private static final long[] HORIZON_CAP_COSTS = {8_000_000L, 16_000_000L, 32_000_000L};

    /**
     * The eight Omega module types in their registration order.
     */
    public enum Kind {
        EVENT_HORIZON("event_horizon_unit", EquipmentSlot.CHEST, 3),
        PHASE_ISOLATION("phase_isolation_unit", EquipmentSlot.LEGS, 3),
        CONTINUITY_ANCHOR("continuity_anchor_unit", EquipmentSlot.CHEST, 1),
        INERTIAL_LOCK("inertial_lock_unit", EquipmentSlot.LEGS, 3),
        VECTOR_FOLD("vector_fold_unit", EquipmentSlot.FEET, 3),
        TACTICAL_ANALYSIS("tactical_analysis_unit", EquipmentSlot.HEAD, 1),
        FIRE_CONTROL_SERVO("fire_control_servo_unit", EquipmentSlot.HEAD, 3),
        RESONANT_FEED("resonant_feed_unit", EquipmentSlot.CHEST, 3);

        private final String moduleId;
        private final EquipmentSlot slot;
        private final int maxStackSize;

        Kind(String moduleId, EquipmentSlot slot, int maxStackSize) {
            this.moduleId = moduleId;
            this.slot = slot;
            this.maxStackSize = maxStackSize;
        }

        public String moduleId() {
            return moduleId;
        }

        public EquipmentSlot slot() {
            return slot;
        }

        public int maxStackSize() {
            return maxStackSize;
        }

        /**
         * {@return the numeric configs of this kind in native declaration order}.
         */
        public List<ResourceLocation> numericConfigKeys() {
            return switch (this) {
                case EVENT_HORIZON -> List.of(SHIELD_CAPACITY, DAMAGE_CAP);
                case PHASE_ISOLATION -> List.of(ISOLATION_PERCENT);
                case CONTINUITY_ANCHOR -> List.of();
                case INERTIAL_LOCK -> List.of(RESISTANCE_PERCENT);
                case VECTOR_FOLD -> List.of(FOLD_RANGE);
                case TACTICAL_ANALYSIS -> List.of(SCAN_RANGE);
                case FIRE_CONTROL_SERVO -> List.of(RECOIL_PERCENT, ASSIST_RANGE, ASSIST_CONE, ASSIST_SPEED);
                case RESONANT_FEED -> List.of(TRANSFER_RATE, RESERVE_ENERGY);
            };
        }

        /**
         * {@return the boolean configs of this kind in native declaration order, after the numeric configs}.
         */
        public List<ResourceLocation> booleanConfigKeys() {
            return switch (this) {
                case EVENT_HORIZON -> List.of();
                case PHASE_ISOLATION -> List.of(PHASE_ARMOR, PHASE_MAGIC, PHASE_DIRECT, PHASE_MAX_HEALTH);
                case CONTINUITY_ANCHOR -> List.of(ANCHOR_DIRECT, ANCHOR_REMOVAL, ANCHOR_COMMAND);
                case INERTIAL_LOCK -> List.of(LOCK_PULL);
                case VECTOR_FOLD -> List.of();
                case TACTICAL_ANALYSIS -> List.of(TARGET_HOSTILE, TARGET_NEUTRAL, TARGET_FRIENDLY, TARGET_PLAYERS);
                case FIRE_CONTROL_SERVO -> List.of(AIM_ASSIST, TARGET_HOSTILE, TARGET_NEUTRAL, TARGET_FRIENDLY, TARGET_PLAYERS);
                case RESONANT_FEED -> List.of(FEED_MAINHAND, FEED_OFFHAND);
            };
        }

        /**
         * {@return the default value of a boolean config of this kind}.
         */
        public boolean defaultBoolean(ResourceLocation key) {
            if (PHASE_ARMOR.equals(key) || PHASE_MAGIC.equals(key) || PHASE_DIRECT.equals(key) || PHASE_MAX_HEALTH.equals(key)) {
                return true;
            } else if (ANCHOR_DIRECT.equals(key) || ANCHOR_REMOVAL.equals(key) || ANCHOR_COMMAND.equals(key)) {
                return true;
            } else if (LOCK_PULL.equals(key)) {
                return true;
            } else if (TARGET_HOSTILE.equals(key)) {
                return true;
            } else if (TARGET_NEUTRAL.equals(key) || TARGET_FRIENDLY.equals(key) || TARGET_PLAYERS.equals(key)) {
                return false;
            } else if (AIM_ASSIST.equals(key)) {
                return true;
            } else if (FEED_MAINHAND.equals(key)) {
                return true;
            } else if (FEED_OFFHAND.equals(key)) {
                return false;
            }
            throw new IllegalArgumentException(this + " has no boolean config " + key);
        }

        /**
         * {@return the required numeric config key, or throws when the key is not numeric on this kind}.
         */
        public ResourceLocation requireNumericKey(String key) {
            for (ResourceLocation candidate : numericConfigKeys()) {
                if (candidate.getPath().equals(key)) {
                    return candidate;
                }
            }
            throw new IllegalArgumentException(this + " has no numeric Omega config named " + key);
        }

        /**
         * {@return the required boolean config key, or throws when the key is not a boolean on this kind}.
         */
        public ResourceLocation requireBooleanKey(String key) {
            for (ResourceLocation candidate : booleanConfigKeys()) {
                if (candidate.getPath().equals(key)) {
                    return candidate;
                }
            }
            throw new IllegalArgumentException(this + " has no boolean Omega config named " + key);
        }
    }

    private final Kind kind;
    private final boolean enabled;
    private final Map<String, Double> numbers;
    private final Map<String, Boolean> flags;

    /**
     * Creates the immutable custom instance for one installed Omega unit. Native Mekanism rebuilds this instance whenever a
     * config is replaced, so the values read here are the live selected values without any static cache.
     *
     * @param module installed module whose native configs are read
     * @param kind   concrete Omega kind
     */
    public OmegaModule(IModule<OmegaModule> module, Kind kind) {
        this.kind = Objects.requireNonNull(kind, "Omega kind cannot be null.");
        this.enabled = module.isEnabled();
        int installedCount = clampCount(kind, module.getInstalledCount());
        Map<String, Double> selectedNumbers = new LinkedHashMap<>();
        for (ResourceLocation key : kind.numericConfigKeys()) {
            ModuleConfig<?> config = module.getConfig(key);
            Object selected = config == null ? defaultConfig(kind, key, installedCount).get() : config.get();
            selectedNumbers.put(key.getPath(), clampNumber(kind, key, installedCount, selected));
        }
        this.numbers = Map.copyOf(selectedNumbers);
        Map<String, Boolean> selectedFlags = new LinkedHashMap<>();
        for (ResourceLocation key : kind.booleanConfigKeys()) {
            ModuleConfig<Boolean> config = module.getConfig(key);
            selectedFlags.put(key.getPath(), config == null ? kind.defaultBoolean(key) : config.get());
        }
        this.flags = Map.copyOf(selectedFlags);
    }

    /**
     * {@return the concrete Omega kind of this installed instance}.
     */
    public Kind getKind() {
        return kind;
    }

    /**
     * {@return whether the unit is enabled in the native Module Tweaker}.
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Gets the selected absolute numeric value of this installed instance. A disabled unit is inert and reports zero.
     *
     * @param key config path, for example {@code shield_capacity}
     *
     * @return selected value, or zero when disabled or when a registered config is missing
     *
     * @throws IllegalArgumentException if the key is not a numeric config of this kind
     */
    public double number(String key) {
        kind.requireNumericKey(key);
        if (!enabled) {
            return 0.0D;
        }
        return numbers.getOrDefault(key, 0.0D);
    }

    /**
     * Gets the selected boolean of this installed instance. A disabled unit is inert and reports false.
     *
     * @param key config path, for example {@code phase_armor}
     *
     * @return selected boolean, or false when disabled or when a registered config is missing
     *
     * @throws IllegalArgumentException if the key is not a boolean config of this kind
     */
    public boolean flag(String key) {
        kind.requireBooleanKey(key);
        if (!enabled) {
            return false;
        }
        return flags.getOrDefault(key, false);
    }

    /**
     * {@return the full prepaid Event Horizon activation price for the selected damage cap tier}.
     *
     * @param damageCap selected damage cap, exactly 0, 80, 40 or 20
     *
     * @throws IllegalArgumentException for any value that is not an Event Horizon cap tier
     */
    public static long eventHorizonActivationCost(double damageCap) {
        if (damageCap == 80.0D) {
            return HORIZON_CAP_COSTS[0];
        } else if (damageCap == 40.0D) {
            return HORIZON_CAP_COSTS[1];
        } else if (damageCap == 20.0D) {
            return HORIZON_CAP_COSTS[2];
        } else if (damageCap == 0.0D) {
            return 0L;
        }
        throw new IllegalArgumentException("Unknown Event Horizon damage cap " + damageCap);
    }

    /**
     * {@return the default native configs of a kind at an installed count, including the enabled switch}.
     */
    public static List<ModuleConfig<?>> defaultConfigs(Kind kind, int installedCount) {
        int count = clampCount(kind, installedCount);
        List<ModuleConfig<?>> configs = new ArrayList<>();
        configs.add(ModuleBooleanConfig.create(ModuleConfig.ENABLED_KEY, true));
        for (ResourceLocation key : kind.numericConfigKeys()) {
            configs.add(defaultConfig(kind, key, count));
        }
        for (ResourceLocation key : kind.booleanConfigKeys()) {
            configs.add(ModuleBooleanConfig.create(key, kind.defaultBoolean(key)));
        }
        return List.copyOf(configs);
    }

    /**
     * {@return every config key of a kind in declaration order, including the native enabled switch}.
     */
    public static List<ResourceLocation> configKeys(Kind kind) {
        List<ResourceLocation> keys = new ArrayList<>(1 + kind.numericConfigKeys().size() + kind.booleanConfigKeys().size());
        keys.add(ModuleConfig.ENABLED_KEY);
        keys.addAll(kind.numericConfigKeys());
        keys.addAll(kind.booleanConfigKeys());
        return Collections.unmodifiableList(keys);
    }

    /**
     * Gets one native config definition for a kind and installed count. This is the same definition used by registration.
     *
     * @throws IllegalArgumentException if the key is not a config of this kind
     */
    public static ModuleConfig<?> configDefinition(Kind kind, ResourceLocation key, int installedCount) {
        if (ModuleConfig.ENABLED_KEY.equals(key)) {
            return ModuleBooleanConfig.create(ModuleConfig.ENABLED_KEY, true);
        } else if (kind.numericConfigKeys().contains(key)) {
            return numericConfig(kind, key, installedCount);
        } else if (kind.booleanConfigKeys().contains(key)) {
            return ModuleBooleanConfig.create(key, kind.defaultBoolean(key));
        }
        throw new IllegalArgumentException(kind + " has no config " + key);
    }

    /**
     * Gets the native numeric enum config of a kind/key/count.
     */
    public static ModuleConfig<?> numericConfig(Kind kind, ResourceLocation key, int installedCount) {
        int count = clampCount(kind, installedCount);
        if (SHIELD_CAPACITY.equals(key)) {
            return shieldCapacityConfig(count);
        } else if (DAMAGE_CAP.equals(key)) {
            return damageCapConfig(count);
        } else if (ISOLATION_PERCENT.equals(key)) {
            return isolationPercentConfig(count);
        } else if (RESISTANCE_PERCENT.equals(key)) {
            return resistancePercentConfig(count);
        } else if (FOLD_RANGE.equals(key)) {
            return foldRangeConfig(count);
        } else if (SCAN_RANGE.equals(key)) {
            return scanRangeConfig(count);
        } else if (RECOIL_PERCENT.equals(key)) {
            return recoilPercentConfig(count);
        } else if (ASSIST_RANGE.equals(key)) {
            return assistRangeConfig(count);
        } else if (ASSIST_CONE.equals(key)) {
            return assistConeConfig(count);
        } else if (ASSIST_SPEED.equals(key)) {
            return assistSpeedConfig(count);
        } else if (TRANSFER_RATE.equals(key)) {
            return transferRateConfig(count);
        } else if (RESERVE_ENERGY.equals(key)) {
            return reserveEnergyConfig(count);
        }
        throw new IllegalArgumentException(kind + " has no numeric config " + key);
    }

    /**
     * {@return the number of selectable enum values for a numeric config at an installed count}.
     */
    public static int numericChoiceCount(Kind kind, ResourceLocation key, int installedCount) {
        int count = clampCount(kind, installedCount);
        if (SHIELD_CAPACITY.equals(key)) {
            //OFF plus one positive capacity per installed unit: OFF/500, OFF/500/1000, OFF/500/1000/2000.
            return count + 1;
        } else if (DAMAGE_CAP.equals(key) || ISOLATION_PERCENT.equals(key) || RESISTANCE_PERCENT.equals(key)
              || FOLD_RANGE.equals(key) || RECOIL_PERCENT.equals(key) || ASSIST_RANGE.equals(key)
              || ASSIST_CONE.equals(key) || ASSIST_SPEED.equals(key) || TRANSFER_RATE.equals(key)) {
            return count + 1;
        } else if (SCAN_RANGE.equals(key)) {
            return ScanRange.values().length;
        } else if (RESERVE_ENERGY.equals(key)) {
            return ReserveEnergy.values().length;
        }
        throw new IllegalArgumentException(kind + " has no numeric config " + key);
    }

    /**
     * {@return the selected absolute number of a native numeric config definition}.
     */
    public static double numberValue(ModuleConfig<?> config) {
        Object value = config.get();
        if (value instanceof NumberChoice choice) {
            return choice.number();
        }
        throw new IllegalArgumentException("Config " + config.name() + " is not an Omega numeric choice");
    }

    /**
     * Adds the exact native tuning configs of a kind to its registry builder. The builder's max stack size is set first; the
     * enabled switch is inserted by the native module builder ahead of these controls.
     */
    public static ModuleData.ModuleDataBuilder<OmegaModule> addTuningConfigs(ModuleData.ModuleDataBuilder<OmegaModule> builder,
          Kind kind) {
        builder.maxStackSize(kind.maxStackSize());
        switch (kind) {
            case EVENT_HORIZON -> builder
                  .addInstalledCountConfig(OmegaModule::shieldCapacityConfig, OmegaModule::shieldCapacityCodec,
                        OmegaModule::shieldCapacityStreamCodec)
                  .addInstalledCountConfig(OmegaModule::damageCapConfig, OmegaModule::damageCapCodec,
                        OmegaModule::damageCapStreamCodec);
            case PHASE_ISOLATION -> builder
                  .addInstalledCountConfig(OmegaModule::isolationPercentConfig, OmegaModule::isolationPercentCodec,
                        OmegaModule::isolationPercentStreamCodec)
                  .addConfig(ModuleBooleanConfig.create(PHASE_ARMOR, true))
                  .addConfig(ModuleBooleanConfig.create(PHASE_MAGIC, true))
                  .addConfig(ModuleBooleanConfig.create(PHASE_DIRECT, true))
                  .addConfig(ModuleBooleanConfig.create(PHASE_MAX_HEALTH, true));
            case CONTINUITY_ANCHOR -> builder
                  .addConfig(ModuleBooleanConfig.create(ANCHOR_DIRECT, true))
                  .addConfig(ModuleBooleanConfig.create(ANCHOR_REMOVAL, true))
                  .addConfig(ModuleBooleanConfig.create(ANCHOR_COMMAND, true));
            case INERTIAL_LOCK -> builder
                  .addInstalledCountConfig(OmegaModule::resistancePercentConfig, OmegaModule::resistancePercentCodec,
                        OmegaModule::resistancePercentStreamCodec)
                  .addConfig(ModuleBooleanConfig.create(LOCK_PULL, true));
            case VECTOR_FOLD -> builder
                  .addInstalledCountConfig(OmegaModule::foldRangeConfig, OmegaModule::foldRangeCodec,
                        OmegaModule::foldRangeStreamCodec);
            case TACTICAL_ANALYSIS -> builder
                  .addConfig(scanRangeConfig(1), scanRangeCodec(1), scanRangeStreamCodec(1))
                  .addConfig(ModuleBooleanConfig.create(TARGET_HOSTILE, true))
                  .addConfig(ModuleBooleanConfig.create(TARGET_NEUTRAL, false))
                  .addConfig(ModuleBooleanConfig.create(TARGET_FRIENDLY, false))
                  .addConfig(ModuleBooleanConfig.create(TARGET_PLAYERS, false));
            case FIRE_CONTROL_SERVO -> builder
                  .addInstalledCountConfig(OmegaModule::recoilPercentConfig, OmegaModule::recoilPercentCodec,
                        OmegaModule::recoilPercentStreamCodec)
                  .addInstalledCountConfig(OmegaModule::assistRangeConfig, OmegaModule::assistRangeCodec,
                        OmegaModule::assistRangeStreamCodec)
                  .addInstalledCountConfig(OmegaModule::assistConeConfig, OmegaModule::assistConeCodec,
                        OmegaModule::assistConeStreamCodec)
                  .addInstalledCountConfig(OmegaModule::assistSpeedConfig, OmegaModule::assistSpeedCodec,
                        OmegaModule::assistSpeedStreamCodec)
                  .addConfig(ModuleBooleanConfig.create(AIM_ASSIST, true))
                  .addConfig(ModuleBooleanConfig.create(TARGET_HOSTILE, true))
                  .addConfig(ModuleBooleanConfig.create(TARGET_NEUTRAL, false))
                  .addConfig(ModuleBooleanConfig.create(TARGET_FRIENDLY, false))
                  .addConfig(ModuleBooleanConfig.create(TARGET_PLAYERS, false));
            case RESONANT_FEED -> builder
                  .addInstalledCountConfig(OmegaModule::transferRateConfig, OmegaModule::transferRateCodec,
                        OmegaModule::transferRateStreamCodec)
                  .addConfig(reserveEnergyConfig(1), reserveEnergyCodec(1), reserveEnergyStreamCodec(1))
                  .addConfig(ModuleBooleanConfig.create(FEED_MAINHAND, true))
                  .addConfig(ModuleBooleanConfig.create(FEED_OFFHAND, false));
        }
        return builder;
    }

    public static ModuleEnumConfig<ShieldCapacity> shieldCapacityConfig(int installedCount) {
        int count = clampCount(Kind.EVENT_HORIZON, installedCount);
        return ModuleEnumConfig.createBounded(SHIELD_CAPACITY, defaultShieldCapacity(count),
              numericChoiceCount(Kind.EVENT_HORIZON, SHIELD_CAPACITY, count));
    }

    public static Codec<ModuleEnumConfig<ShieldCapacity>> shieldCapacityCodec(int installedCount) {
        int count = clampCount(Kind.EVENT_HORIZON, installedCount);
        return strictSavedCodec(ShieldCapacity.values(), ShieldCapacity.class,
              numericChoiceCount(Kind.EVENT_HORIZON, SHIELD_CAPACITY, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<ShieldCapacity>> shieldCapacityStreamCodec(int installedCount) {
        int count = clampCount(Kind.EVENT_HORIZON, installedCount);
        return strictStreamCodec(ShieldCapacity.values(), ShieldCapacity.class,
              numericChoiceCount(Kind.EVENT_HORIZON, SHIELD_CAPACITY, count));
    }

    public static ModuleEnumConfig<DamageCap> damageCapConfig(int installedCount) {
        return ModuleEnumConfig.createBounded(DAMAGE_CAP, defaultDamageCap(clampCount(Kind.EVENT_HORIZON, installedCount)),
              numericChoiceCount(Kind.EVENT_HORIZON, DAMAGE_CAP, installedCount));
    }

    public static Codec<ModuleEnumConfig<DamageCap>> damageCapCodec(int installedCount) {
        int count = clampCount(Kind.EVENT_HORIZON, installedCount);
        return strictSavedCodec(DamageCap.values(), DamageCap.class,
              numericChoiceCount(Kind.EVENT_HORIZON, DAMAGE_CAP, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<DamageCap>> damageCapStreamCodec(int installedCount) {
        int count = clampCount(Kind.EVENT_HORIZON, installedCount);
        return strictStreamCodec(DamageCap.values(), DamageCap.class,
              numericChoiceCount(Kind.EVENT_HORIZON, DAMAGE_CAP, count));
    }

    public static ModuleEnumConfig<IsolationPercent> isolationPercentConfig(int installedCount) {
        int count = clampCount(Kind.PHASE_ISOLATION, installedCount);
        return ModuleEnumConfig.createBounded(ISOLATION_PERCENT, defaultIsolationPercent(count),
              numericChoiceCount(Kind.PHASE_ISOLATION, ISOLATION_PERCENT, count));
    }

    public static Codec<ModuleEnumConfig<IsolationPercent>> isolationPercentCodec(int installedCount) {
        int count = clampCount(Kind.PHASE_ISOLATION, installedCount);
        return strictSavedCodec(IsolationPercent.values(), IsolationPercent.class,
              numericChoiceCount(Kind.PHASE_ISOLATION, ISOLATION_PERCENT, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<IsolationPercent>> isolationPercentStreamCodec(int installedCount) {
        int count = clampCount(Kind.PHASE_ISOLATION, installedCount);
        return strictStreamCodec(IsolationPercent.values(), IsolationPercent.class,
              numericChoiceCount(Kind.PHASE_ISOLATION, ISOLATION_PERCENT, count));
    }

    public static ModuleEnumConfig<ResistancePercent> resistancePercentConfig(int installedCount) {
        int count = clampCount(Kind.INERTIAL_LOCK, installedCount);
        return ModuleEnumConfig.createBounded(RESISTANCE_PERCENT, defaultResistancePercent(count),
              numericChoiceCount(Kind.INERTIAL_LOCK, RESISTANCE_PERCENT, count));
    }

    public static Codec<ModuleEnumConfig<ResistancePercent>> resistancePercentCodec(int installedCount) {
        int count = clampCount(Kind.INERTIAL_LOCK, installedCount);
        return strictSavedCodec(ResistancePercent.values(), ResistancePercent.class,
              numericChoiceCount(Kind.INERTIAL_LOCK, RESISTANCE_PERCENT, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<ResistancePercent>> resistancePercentStreamCodec(int installedCount) {
        int count = clampCount(Kind.INERTIAL_LOCK, installedCount);
        return strictStreamCodec(ResistancePercent.values(), ResistancePercent.class,
              numericChoiceCount(Kind.INERTIAL_LOCK, RESISTANCE_PERCENT, count));
    }

    public static ModuleEnumConfig<FoldRange> foldRangeConfig(int installedCount) {
        int count = clampCount(Kind.VECTOR_FOLD, installedCount);
        return ModuleEnumConfig.createBounded(FOLD_RANGE, defaultFoldRange(count),
              numericChoiceCount(Kind.VECTOR_FOLD, FOLD_RANGE, count));
    }

    public static Codec<ModuleEnumConfig<FoldRange>> foldRangeCodec(int installedCount) {
        int count = clampCount(Kind.VECTOR_FOLD, installedCount);
        return strictSavedCodec(FoldRange.values(), FoldRange.class,
              numericChoiceCount(Kind.VECTOR_FOLD, FOLD_RANGE, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<FoldRange>> foldRangeStreamCodec(int installedCount) {
        int count = clampCount(Kind.VECTOR_FOLD, installedCount);
        return strictStreamCodec(FoldRange.values(), FoldRange.class,
              numericChoiceCount(Kind.VECTOR_FOLD, FOLD_RANGE, count));
    }

    public static ModuleEnumConfig<ScanRange> scanRangeConfig(int installedCount) {
        return ModuleEnumConfig.createBounded(SCAN_RANGE, ScanRange.BLOCKS_32, ScanRange.values().length);
    }

    public static Codec<ModuleEnumConfig<ScanRange>> scanRangeCodec(int installedCount) {
        return strictSavedCodec(ScanRange.values(), ScanRange.class, ScanRange.values().length);
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<ScanRange>> scanRangeStreamCodec(int installedCount) {
        return strictStreamCodec(ScanRange.values(), ScanRange.class, ScanRange.values().length);
    }

    public static ModuleEnumConfig<RecoilPercent> recoilPercentConfig(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return ModuleEnumConfig.createBounded(RECOIL_PERCENT, defaultRecoilPercent(count),
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, RECOIL_PERCENT, count));
    }

    public static Codec<ModuleEnumConfig<RecoilPercent>> recoilPercentCodec(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return strictSavedCodec(RecoilPercent.values(), RecoilPercent.class,
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, RECOIL_PERCENT, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<RecoilPercent>> recoilPercentStreamCodec(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return strictStreamCodec(RecoilPercent.values(), RecoilPercent.class,
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, RECOIL_PERCENT, count));
    }

    public static ModuleEnumConfig<AssistRange> assistRangeConfig(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return ModuleEnumConfig.createBounded(ASSIST_RANGE, defaultAssistRange(count),
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_RANGE, count));
    }

    public static Codec<ModuleEnumConfig<AssistRange>> assistRangeCodec(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return strictSavedCodec(AssistRange.values(), AssistRange.class,
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_RANGE, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<AssistRange>> assistRangeStreamCodec(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return strictStreamCodec(AssistRange.values(), AssistRange.class,
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_RANGE, count));
    }

    public static ModuleEnumConfig<AssistCone> assistConeConfig(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return ModuleEnumConfig.createBounded(ASSIST_CONE, defaultAssistCone(count),
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_CONE, count));
    }

    public static Codec<ModuleEnumConfig<AssistCone>> assistConeCodec(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return strictSavedCodec(AssistCone.values(), AssistCone.class,
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_CONE, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<AssistCone>> assistConeStreamCodec(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return strictStreamCodec(AssistCone.values(), AssistCone.class,
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_CONE, count));
    }

    public static ModuleEnumConfig<AssistSpeed> assistSpeedConfig(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return ModuleEnumConfig.createBounded(ASSIST_SPEED, defaultAssistSpeed(count),
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_SPEED, count));
    }

    public static Codec<ModuleEnumConfig<AssistSpeed>> assistSpeedCodec(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return strictSavedCodec(AssistSpeed.values(), AssistSpeed.class,
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_SPEED, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<AssistSpeed>> assistSpeedStreamCodec(int installedCount) {
        int count = clampCount(Kind.FIRE_CONTROL_SERVO, installedCount);
        return strictStreamCodec(AssistSpeed.values(), AssistSpeed.class,
              numericChoiceCount(Kind.FIRE_CONTROL_SERVO, ASSIST_SPEED, count));
    }

    public static ModuleEnumConfig<TransferRate> transferRateConfig(int installedCount) {
        int count = clampCount(Kind.RESONANT_FEED, installedCount);
        return ModuleEnumConfig.createBounded(TRANSFER_RATE, defaultTransferRate(count),
              numericChoiceCount(Kind.RESONANT_FEED, TRANSFER_RATE, count));
    }

    public static Codec<ModuleEnumConfig<TransferRate>> transferRateCodec(int installedCount) {
        int count = clampCount(Kind.RESONANT_FEED, installedCount);
        return strictSavedCodec(TransferRate.values(), TransferRate.class,
              numericChoiceCount(Kind.RESONANT_FEED, TRANSFER_RATE, count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<TransferRate>> transferRateStreamCodec(int installedCount) {
        int count = clampCount(Kind.RESONANT_FEED, installedCount);
        return strictStreamCodec(TransferRate.values(), TransferRate.class,
              numericChoiceCount(Kind.RESONANT_FEED, TRANSFER_RATE, count));
    }

    public static ModuleEnumConfig<ReserveEnergy> reserveEnergyConfig(int installedCount) {
        return ModuleEnumConfig.createBounded(RESERVE_ENERGY, ReserveEnergy.JOULES_64M, ReserveEnergy.values().length);
    }

    public static Codec<ModuleEnumConfig<ReserveEnergy>> reserveEnergyCodec(int installedCount) {
        return strictSavedCodec(ReserveEnergy.values(), ReserveEnergy.class, ReserveEnergy.values().length);
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<ReserveEnergy>> reserveEnergyStreamCodec(int installedCount) {
        return strictStreamCodec(ReserveEnergy.values(), ReserveEnergy.class, ReserveEnergy.values().length);
    }

    private static int clampCount(Kind kind, int installedCount) {
        return Math.max(1, Math.min(kind.maxStackSize(), installedCount));
    }

    private static ModuleConfig<?> defaultConfig(Kind kind, ResourceLocation key, int installedCount) {
        return numericConfig(kind, key, installedCount);
    }

    private static double clampNumber(Kind kind, ResourceLocation key, int installedCount, Object selected) {
        int count = clampCount(kind, installedCount);
        Object fallback = defaultConfig(kind, key, count).get();
        if (selected instanceof Enum<?> enumValue && selected instanceof NumberChoice choice && fallback instanceof Enum<?> fallbackEnum
              && enumValue.getDeclaringClass() == fallbackEnum.getDeclaringClass()
              && enumValue.ordinal() < numericChoiceCount(kind, key, count)) {
            return choice.number();
        }
        return fallback instanceof NumberChoice choice ? choice.number() : 0.0D;
    }

    private static ShieldCapacity defaultShieldCapacity(int count) {
        return switch (count) {
            case 1 -> ShieldCapacity.SHIELD_500;
            case 2 -> ShieldCapacity.SHIELD_1_000;
            default -> ShieldCapacity.SHIELD_2_000;
        };
    }

    private static DamageCap defaultDamageCap(int count) {
        return switch (count) {
            case 1 -> DamageCap.HP_80;
            case 2 -> DamageCap.HP_40;
            default -> DamageCap.HP_20;
        };
    }

    private static IsolationPercent defaultIsolationPercent(int count) {
        return switch (count) {
            case 1 -> IsolationPercent.PERCENT_50;
            case 2 -> IsolationPercent.PERCENT_75;
            default -> IsolationPercent.PERCENT_100;
        };
    }

    private static ResistancePercent defaultResistancePercent(int count) {
        return switch (count) {
            case 1 -> ResistancePercent.PERCENT_50;
            case 2 -> ResistancePercent.PERCENT_75;
            default -> ResistancePercent.PERCENT_100;
        };
    }

    private static FoldRange defaultFoldRange(int count) {
        return switch (count) {
            case 1 -> FoldRange.BLOCKS_8;
            case 2 -> FoldRange.BLOCKS_12;
            default -> FoldRange.BLOCKS_16;
        };
    }

    private static RecoilPercent defaultRecoilPercent(int count) {
        return switch (count) {
            case 1 -> RecoilPercent.PERCENT_20;
            case 2 -> RecoilPercent.PERCENT_35;
            default -> RecoilPercent.PERCENT_50;
        };
    }

    private static AssistRange defaultAssistRange(int count) {
        return switch (count) {
            case 1 -> AssistRange.BLOCKS_32;
            case 2 -> AssistRange.BLOCKS_48;
            default -> AssistRange.BLOCKS_64;
        };
    }

    private static AssistCone defaultAssistCone(int count) {
        return switch (count) {
            case 1 -> AssistCone.DEGREES_2;
            case 2 -> AssistCone.DEGREES_3;
            default -> AssistCone.DEGREES_4;
        };
    }

    private static AssistSpeed defaultAssistSpeed(int count) {
        return switch (count) {
            case 1 -> AssistSpeed.DEGREES_PER_TICK_0_5;
            case 2 -> AssistSpeed.DEGREES_PER_TICK_0_75;
            default -> AssistSpeed.DEGREES_PER_TICK_1_0;
        };
    }

    private static TransferRate defaultTransferRate(int count) {
        return switch (count) {
            case 1 -> TransferRate.JOULES_250_000;
            case 2 -> TransferRate.JOULES_500_000;
            default -> TransferRate.JOULES_1_000_000;
        };
    }

    private static <T extends Enum<T> & IHasTextComponent & StringRepresentable> Codec<ModuleEnumConfig<T>> strictSavedCodec(T[] values, Class<T> type,
          int selectableCount) {
        //StringRepresentable.fromEnum requires E extends Enum<E> & StringRepresentable, which the IHasTextComponent bound does
        //not imply statically; every Omega choice implements both, so the helper narrows the bound and checks the array once.
        Codec<T> enumCodec = stringRepresentableCodec(type, values);
        Codec<ModuleEnumConfig<T>> base = ModuleEnumConfig.codec(enumCodec, type, selectableCount);
        return new Codec<>() {
            @Override
            public <O> DataResult<Pair<ModuleEnumConfig<T>, O>> decode(DynamicOps<O> ops, O input) {
                return base.decode(ops, input).flatMap(pair -> {
                    ModuleEnumConfig<T> config = pair.getFirst();
                    if (config.get().ordinal() >= selectableCount) {
                        return DataResult.error(() -> "Selected " + type.getSimpleName() + " " + config.get()
                              + " exceeds the " + selectableCount + " selectable values of this installed count");
                    }
                    return DataResult.success(pair);
                });
            }

            @Override
            public <O> DataResult<O> encode(ModuleEnumConfig<T> input, DynamicOps<O> ops, O prefix) {
                if (input.get().ordinal() >= selectableCount) {
                    return DataResult.error(() -> "Cannot encode " + type.getSimpleName() + " " + input.get()
                          + " above the " + selectableCount + " selectable values of this installed count");
                }
                return base.encode(input, ops, prefix);
            }
        };
    }

    private static <T extends Enum<T> & IHasTextComponent> StreamCodec<ByteBuf, ModuleEnumConfig<T>> strictStreamCodec(T[] values,
          Class<T> type, int selectableCount) {
        StreamCodec<ByteBuf, T> enumCodec = new StreamCodec<>() {
            @Override
            public T decode(ByteBuf buffer) {
                int ordinal = ByteBufCodecs.VAR_INT.decode(buffer);
                if (ordinal < 0 || ordinal >= values.length) {
                    throw new DecoderException("Invalid " + type.getSimpleName() + " ordinal " + ordinal);
                }
                return values[ordinal];
            }

            @Override
            public void encode(ByteBuf buffer, T value) {
                if (value == null || value.ordinal() < 0 || value.ordinal() >= values.length) {
                    throw new EncoderException("Invalid " + type.getSimpleName() + " value");
                }
                ByteBufCodecs.VAR_INT.encode(buffer, value.ordinal());
            }
        };
        StreamCodec<ByteBuf, ModuleEnumConfig<T>> base = ModuleEnumConfig.streamCodec(enumCodec, type, selectableCount);
        return new StreamCodec<>() {
            @Override
            public ModuleEnumConfig<T> decode(ByteBuf buffer) {
                ModuleEnumConfig<T> config = base.decode(buffer);
                if (config.get().ordinal() >= selectableCount) {
                    throw new DecoderException("Selected " + type.getSimpleName() + " " + config.get()
                          + " exceeds the " + selectableCount + " selectable values of this installed count");
                }
                return config;
            }

            @Override
            public void encode(ByteBuf buffer, ModuleEnumConfig<T> config) {
                if (config.get().ordinal() >= selectableCount) {
                    throw new EncoderException("Cannot encode " + type.getSimpleName() + " " + config.get()
                          + " above the " + selectableCount + " selectable values of this installed count");
                }
                base.encode(buffer, config);
            }
        };
    }

    /**
     * Builds the native name codec of an Omega choice array.
     *
     * <p>{@code StringRepresentable.fromEnum} is bound as {@code E extends Enum<E> & StringRepresentable}, while a generic
     * helper can only carry the {@link IHasTextComponent} upper bound. Every concrete Omega enum implements both, so this
     * helper narrows the bound, verifies the array matches {@code type} and then delegates to the native factory. Nothing is
     * loosened: a value that is not a {@link StringRepresentable} fails immediately.
     */
    private static <E extends Enum<E> & IHasTextComponent & StringRepresentable> Codec<E> stringRepresentableCodec(
          Class<E> type, E[] values) {
        if (values.length == 0) {
            throw new IllegalArgumentException("Omega config " + type.getName() + " declares no choices");
        }
        for (E value : values) {
            if (value == null) {
                throw new IllegalArgumentException("Omega config " + type.getName() + " declares a null choice");
            }
        }
        return StringRepresentable.fromEnum(() -> values);
    }

    private static ResourceLocation id(String path) {
        return MekanismArmory.id(path);
    }

    /**
     * Common numeric enum callback used by the installed instance and by exact config tests.
     */
    public interface NumberChoice {
        double number();
    }

    private static Component label(String value) {
        return Component.literal(value);
    }

    public enum ShieldCapacity implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        SHIELD_500(500, "500"),
        SHIELD_1_000(1_000, "1000"),
        SHIELD_2_000(2_000, "2000");

        private static final ShieldCapacity[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        ShieldCapacity(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    /**
     * Intentional inverted order: OFF, then the stronger cap first, so the installed-count prefix is OFF/80, OFF/80/40 and
     * OFF/80/40/20. The highest ordinal is the one-unit default tier at three installed units.
     */
    public enum DamageCap implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        HP_80(80, "80"),
        HP_40(40, "40"),
        HP_20(20, "20");

        private static final DamageCap[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        DamageCap(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum IsolationPercent implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        PERCENT_50(50, "50"),
        PERCENT_75(75, "75"),
        PERCENT_100(100, "100");

        private static final IsolationPercent[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        IsolationPercent(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum ResistancePercent implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        PERCENT_50(50, "50"),
        PERCENT_75(75, "75"),
        PERCENT_100(100, "100");

        private static final ResistancePercent[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        ResistancePercent(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum FoldRange implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        BLOCKS_8(8, "8"),
        BLOCKS_12(12, "12"),
        BLOCKS_16(16, "16");

        private static final FoldRange[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        FoldRange(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum ScanRange implements IHasTextComponent, StringRepresentable, NumberChoice {
        BLOCKS_16(16, "16"),
        BLOCKS_32(32, "32"),
        BLOCKS_64(64, "64");

        private static final ScanRange[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        ScanRange(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum RecoilPercent implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        PERCENT_20(20, "20"),
        PERCENT_35(35, "35"),
        PERCENT_50(50, "50");

        private static final RecoilPercent[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        RecoilPercent(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum AssistRange implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        BLOCKS_32(32, "32"),
        BLOCKS_48(48, "48"),
        BLOCKS_64(64, "64");

        private static final AssistRange[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        AssistRange(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum AssistCone implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        DEGREES_2(2, "2"),
        DEGREES_3(3, "3"),
        DEGREES_4(4, "4");

        private static final AssistCone[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        AssistCone(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum AssistSpeed implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        DEGREES_PER_TICK_0_5(0.5D, "0.5"),
        DEGREES_PER_TICK_0_75(0.75D, "0.75"),
        DEGREES_PER_TICK_1_0(1.0D, "1");

        private static final AssistSpeed[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        AssistSpeed(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum TransferRate implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        JOULES_250_000(250_000, "250k"),
        JOULES_500_000(500_000, "500k"),
        JOULES_1_000_000(1_000_000, "1M");

        private static final TransferRate[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        TransferRate(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }

    public enum ReserveEnergy implements IHasTextComponent, StringRepresentable, NumberChoice {
        OFF(0, "0"),
        JOULES_16M(16_000_000, "16M"),
        JOULES_64M(64_000_000, "64M"),
        JOULES_128M(128_000_000, "128M");

        private static final ReserveEnergy[] VALUES = values();
        private final double number;
        private final String serializedName;
        private final Component text;

        ReserveEnergy(double number, String label) {
            this.number = number;
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.text = label(label);
        }

        @Override
        public double number() {
            return number;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        @Override
        public Component getTextComponent() {
            return text;
        }
    }
}
