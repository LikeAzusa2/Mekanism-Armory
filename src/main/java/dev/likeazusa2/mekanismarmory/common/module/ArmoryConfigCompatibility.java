package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapLike;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import mekanism.api.MekanismAPI;
import mekanism.api.SerializationConstants;
import mekanism.api.gear.config.ModuleConfig;
import net.minecraft.resources.ResourceLocation;

/**
 * Saved-data read compatibility for the Armory units after the removal of the universal output power config.
 *
 * <p>The native module config list codec is positional: saved element {@code i} is decoded by the codec declared at index
 * {@code i}, and encoding requires the list length to equal the number of declared configs exactly. The eight established
 * units used to declare the native enabled switch, the removed {@code mekanismarmory:effect_multiplier} config, optionally
 * the Gravitational Confinement range, and then their unit specific configs. They now declare the enabled switch, optionally
 * the range, and the same specific configs, so an old list cannot be decoded positionally: every element after the removed
 * multiplier would shift onto the wrong codec.
 *
 * <p>This wrapper projects a saved list before the unmodified native codec sees it. It removes only the exact obsolete names
 * supplied by the caller (the literal {@code effect_multiplier} for the eight established units and the removed Quantum
 * ability config for the Quantum Judgment Unit), keeps every retained element verbatim, orders retained elements by the
 * current declaration, and fills a config that has no saved element with the serialized native default of the same installed
 * count and the same position. The defaults are obtained by encoding {@link mekanism.api.gear.ModuleData#defaultConfigs(int)}
 * with the same native codec, so each filler uses its own config codec instead of assuming a boolean.
 *
 * <p>The old multiplier value is ignored completely; retained specific selections stay unchanged except for the exact
 * retired enum names documented below. A list whose names already match the current declaration uses the native decoder, so current
 * saves and their invalid values keep the exact native behaviour. Unknown names, duplicate names and obsolete duplicates are
 * rejected before decoding; malformed retained values are rejected by the native decoder afterwards. Encoding always delegates
 * to the native codec, so new saves contain no obsolete entry, and the whole mechanism is installed only on saved data of the
 * twenty-two exact Armory module ids, never on the native stream codec or on any other module.
 *
 * <p>The four Meka-Rifle units never declared the removed multiplier: they are registered after all sword units and only ever
 * carried the native enabled switch plus their own appended installed-count configs. They are nevertheless routed through the
 * same projection with an <em>empty</em> obsolete set, as are the sniper unit and seven Omega units, so a saved list that predates a later appended config is completed with
 * the native default of the current installed count instead of failing positionally, while every retained value, duplicate
 * name, unknown name and malformed value keeps the same strict behaviour as for the sword units.
 *
 * <p>Values are not rewritten in general. The temporal {@code attack_speed_bonus} entry's enum
 * shrank from {@code 0, 0.4, 0.8, 1.2, 1.6, 2.4} to {@code 0, 0.8, 1.6, 2.4, 3.0}: the two removed names
 * {@code attack_speed_0_4} and {@code attack_speed_1_2} are migrated to the surviving {@code attack_speed_0_0} and
 * {@code attack_speed_0_8}. This rewrite runs both for an old list and for an element that already carries the current name,
 * so a save that only lost the value never reaches the native decoder with a name the enum no longer knows. Names that still
 * exist stay untouched, unknown or malformed values stay a strict native error, and no enum choice, default or network form is
 * invented.
 * The kinetic {@code kinetic_shot_interval} entry similarly rewrites only {@code ticks_20/ticks_15/ticks_10} to
 * {@code rpm_240/rpm_400/rpm_680}. Its key and list position stay unchanged; current network codecs know only the new enum.
 */
public final class ArmoryConfigCompatibility {

    /**
     * Literal name of the removed universal output power config. It is used only for saved-data migration.
     */
    public static final ResourceLocation LEGACY_EFFECT_MULTIPLIER = ResourceLocation.fromNamespaceAndPath("mekanismarmory",
          "effect_multiplier");

    /**
     * Literal name of the removed Quantum Judgment ability config. It is used only for saved-data migration.
     */
    public static final ResourceLocation LEGACY_QUANTUM_ABILITY = ResourceLocation.fromNamespaceAndPath("mekanismarmory",
          "active_ability");

    private static final Set<ResourceLocation> ESTABLISHED_UNITS = Set.of(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "atomic_disintegration_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "phase_breaker_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "phase_penetration_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "temporal_overdrive_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "nuclear_damage_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "antimatter_execution_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "chain_fission_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "gravitational_confinement_unit"));

    private static final ResourceLocation QUANTUM_JUDGMENT_UNIT = ResourceLocation.fromNamespaceAndPath("mekanismarmory",
          "quantum_judgment_unit");

    private static final Set<ResourceLocation> PISTOL_UNITS = Set.of(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "rapid_acquisition_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "wide_scan_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "pulse_amplification_unit"));
    private static final ResourceLocation ELECTROMAGNETIC_ACCELERATION_UNIT = ResourceLocation.fromNamespaceAndPath("mekanismarmory",
          "electromagnetic_acceleration_unit");

    /**
     * The seven Omega suit units. They were introduced with their current native layout, so no obsolete config is ever removed
     * from them; routing their saved lists through the projection gives them the same strict duplicate/unknown-name rejection
     * and appended-default completion as the rifle and sniper units while their native network codec stays untouched.
     */
    private static final Set<ResourceLocation> OMEGA_UNITS = Set.of(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "event_horizon_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "phase_isolation_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "continuity_anchor_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "inertial_lock_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "vector_fold_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "tactical_analysis_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "fire_control_servo_unit"));

    /**
     * The four Meka-Rifle units. None of them ever declared an obsolete config, so their saved list is only completed with the
     * native defaults of the installed count; no config name is ever dropped or rewritten.
     */
    private static final Set<ResourceLocation> RIFLE_UNITS = Set.of(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "laser_amplification_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "radiation_projection_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "kinetic_firing_unit"),
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "chemical_spraying_unit"));

    /**
     * The single unit whose saved attack speed selection lost two exact old choices to the current five-step enum.
     */
    private static final ResourceLocation TEMPORAL_OVERDRIVE_UNIT = ResourceLocation.fromNamespaceAndPath("mekanismarmory",
          "temporal_overdrive_unit");

    /**
     * Saved name of the temporal attack speed config. It is only consulted on saved data of {@link #TEMPORAL_OVERDRIVE_UNIT}.
     */
    private static final ResourceLocation ATTACK_SPEED_BONUS = ResourceLocation.fromNamespaceAndPath("mekanismarmory",
          "attack_speed_bonus");

    /**
     * Exact removed temporal attack speed names and the surviving name they migrate to.
     *
     * <p>The five-step temporal enum {@code 0, 0.8, 1.6, 2.4, 3.0} replaced the six-step enum {@code 0, 0.4, 0.8, 1.2, 1.6,
     * 2.4}, whose installed-count caps were {@code 0.8 / 1.6 / 2.4}. Under the old caps {@code 0.4} was a selectable value
     * for 1, 2 and 3 installed units, and {@code 1.2} was selectable for 2 and 3 installed units while a one-unit weapon
     * never accepted it. The two surviving choices are the explicit migration floor of those removed values:
     * {@code 0.4} folds into {@code 0.0} and {@code 1.2} folds into {@code 0.8}. This is a deliberate migration choice, not
     * a recovered historical value, and it never widens what a unit could legitimately hold. Names that still exist stay
     * untouched, and every other config, unit, saved value and network encoding is left alone.
     */
    private static final Map<String, String> TEMPORAL_ATTACK_SPEED_ALIASES = Map.of(
          "attack_speed_0_4", "attack_speed_0_0",
          "attack_speed_1_2", "attack_speed_0_8");

    private static final ResourceLocation KINETIC_FIRING_UNIT = ResourceLocation.fromNamespaceAndPath("mekanismarmory",
          "kinetic_firing_unit");
    private static final ResourceLocation KINETIC_SHOT_INTERVAL = ResourceLocation.fromNamespaceAndPath("mekanismarmory",
          "kinetic_shot_interval");
    private static final Map<String, String> KINETIC_RATE_ALIASES = Map.of(
          "ticks_20", "rpm_240",
          "ticks_15", "rpm_400",
          "ticks_10", "rpm_680");

    /**
     * Lowest installed count for which the removed {@code 1.2} value was historically valid. A one-unit weapon never
     * accepted it, so that exact save stays a strict error instead of being floored to {@code 0.8}.
     */
    private static final int LEGACY_1_2_MINIMUM_COUNT = 2;

    private ArmoryConfigCompatibility() {
    }

    /**
     * Gets the exact obsolete config names that may be removed from a saved config list of the given module id.
     *
     * @param moduleId registry id of the module whose saved data is being decoded, or {@code null} for an unregistered module
     *
     * @return the obsolete names of an exact Armory unit, or {@code null} when the module is not one of the Armory units; the
     * four Meka-Rifle, sniper and seven Omega units return an empty set because nothing was ever removed from them
     */
    public static Set<ResourceLocation> obsoleteNames(ResourceLocation moduleId) {
        if (moduleId == null) {
            return null;
        }
        if (ESTABLISHED_UNITS.contains(moduleId)) {
            return Set.of(LEGACY_EFFECT_MULTIPLIER);
        } else if (QUANTUM_JUDGMENT_UNIT.equals(moduleId)) {
            return Set.of(LEGACY_QUANTUM_ABILITY);
        } else if (RIFLE_UNITS.contains(moduleId)) {
            //Nothing was ever removed from the rifle units; only missing appended configs are filled with native defaults.
            return Set.of();
        } else if (ELECTROMAGNETIC_ACCELERATION_UNIT.equals(moduleId) || PISTOL_UNITS.contains(moduleId)) {
            //Complete appended sniper and pistol settings by name, retaining strict native enum validation and duplicate rejection.
            return Set.of();
        } else if (OMEGA_UNITS.contains(moduleId)) {
            //Omega units never had an obsolete config. The empty projection set still enforces unique and known names and
            //fills a missing appended control, which the positional native list codec would otherwise accept partially.
            return Set.of();
        }
        return null;
    }

    /**
     * {@return whether the exact module id is the Temporal Overdrive Unit, i.e. the only unit whose saved attack speed config
     * migrates the two removed enum names}.
     *
     * @param moduleId registry id of the module whose saved data is being decoded, or {@code null} for an unregistered module
     */
    public static boolean migratesTemporalAttackSpeed(ResourceLocation moduleId) {
        return TEMPORAL_OVERDRIVE_UNIT.equals(moduleId);
    }

    /** {@return whether saved values belong to the exact Kinetic Firing Unit} */
    public static boolean migratesKineticShotInterval(ResourceLocation moduleId) {
        return KINETIC_FIRING_UNIT.equals(moduleId);
    }

    /**
     * Wraps the native saved data codec of one exact Armory unit with the obsolete-list projection.
     *
     * @param nativeCodec   unmodified native saved data codec of the unit
     * @param defaults      current native default configs of the installed count, in declaration order
     * @param obsoleteNames exact obsolete names that may be dropped from an old saved list
     *
     * @return a codec that encodes unchanged and projects an old saved list before native decoding
     */
    public static Codec<List<ModuleConfig<?>>> forArmorySaves(Codec<List<ModuleConfig<?>>> nativeCodec,
          List<ModuleConfig<?>> defaults, Set<ResourceLocation> obsoleteNames) {
        return forArmorySaves(nativeCodec, defaults, obsoleteNames, false, 0);
    }

    /**
     * Wraps the native saved data codec of one exact Armory unit with the obsolete-list projection.
     *
     * @param nativeCodec          unmodified native saved data codec of the unit
     * @param defaults             current native default configs of the installed count, in declaration order
     * @param obsoleteNames        exact obsolete names that may be dropped from an old saved list
     * @param temporalAttackSpeed  whether the unit owns the temporal attack speed config, so the two removed enum names may be
     *                             migrated; no other unit ever gets a value rewrite
     * @param installedCount       number of installed units this codec was requested for, used to bound which removed temporal
     *                             value was ever valid; ignored for every non-temporal unit
     *
     * @return a codec that encodes unchanged and projects an old saved list before native decoding
     */
    public static Codec<List<ModuleConfig<?>>> forArmorySaves(Codec<List<ModuleConfig<?>>> nativeCodec,
          List<ModuleConfig<?>> defaults, Set<ResourceLocation> obsoleteNames, boolean temporalAttackSpeed,
          int installedCount) {
        return forArmorySaves(nativeCodec, defaults, obsoleteNames, temporalAttackSpeed, false, installedCount);
    }

    /**
     * Wraps only native SAVE decoding, with exact unit-scoped enum aliases and appended native defaults.
     * Encoding and native stream codecs are unchanged; malformed values remain native errors.
     */
    public static Codec<List<ModuleConfig<?>>> forArmorySaves(Codec<List<ModuleConfig<?>>> nativeCodec,
          List<ModuleConfig<?>> defaults, Set<ResourceLocation> obsoleteNames, boolean temporalAttackSpeed,
          boolean kineticShotInterval, int installedCount) {
        Objects.requireNonNull(nativeCodec, "Native module config codec cannot be null.");
        Objects.requireNonNull(defaults, "Module config defaults cannot be null.");
        Objects.requireNonNull(obsoleteNames, "Obsolete config names cannot be null.");
        Set<ResourceLocation> obsolete = Set.copyOf(obsoleteNames);
        return new Codec<>() {
            @Override
            public <T> DataResult<Pair<List<ModuleConfig<?>>, T>> decode(DynamicOps<T> ops, T input) {
                DataResult<List<T>> rawResult = rawList(ops, input);
                //Not a list at all: let the native codec report the exact structural error.
                if (rawResult.result().isEmpty()) {
                    return nativeCodec.decode(ops, input);
                }
                List<T> raw = rawResult.result().get();
                //Current shape: the names already match the declaration, so only exact removed enum values are rewritten.
                //Everything else keeps the exact native behaviour, including every native success and error.
                if (matchesCurrentShape(ops, raw, defaults)) {
                    List<T> migrated = applyValueAliases(ops, raw, defaults, temporalAttackSpeed, kineticShotInterval, installedCount);
                    if (migrated == raw) {
                        return nativeCodec.decode(ops, input);
                    }
                    return nativeCodec.decode(ops, ops.createList(migrated.stream()));
                }
                DataResult<List<T>> projection = project(ops, raw, defaults, obsolete, nativeCodec, temporalAttackSpeed,
                          kineticShotInterval, installedCount);
                if (projection.result().isEmpty()) {
                    //Ambiguous or malformed obsolete data must fail strictly instead of being guessed at.
                    String message = projection.error().map(error -> error.message())
                          .orElse("Could not migrate the saved Armory module configs");
                    return DataResult.error(() -> message);
                }
                return nativeCodec.decode(ops, ops.createList(projection.result().get().stream()));
            }

            @Override
            public <T> DataResult<T> encode(List<ModuleConfig<?>> input, DynamicOps<T> ops, T prefix) {
                //New saves contain only the current declared entries; no compatibility data is written.
                return nativeCodec.encode(input, ops, prefix);
            }

            @Override
            public String toString() {
                return "ArmoryConfigCompatibility[" + nativeCodec + "]";
            }
        };
    }

    private static <T> DataResult<List<T>> rawList(DynamicOps<T> ops, T input) {
        return ops.getList(input).map(consumer -> {
            List<T> elements = new ArrayList<>();
            consumer.accept(elements::add);
            return elements;
        });
    }

    /**
     * {@return whether the saved names already equal the current declared names in declaration order}.
     */
    private static <T> boolean matchesCurrentShape(DynamicOps<T> ops, List<T> raw, List<ModuleConfig<?>> defaults) {
        if (raw.size() != defaults.size()) {
            return false;
        }
        for (int index = 0; index < raw.size(); index++) {
            if (!defaults.get(index).name().equals(configName(ops, raw.get(index)))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Orders the retained saved elements by the current declaration and fills every missing config with the serialized native
     * default of the same installed count and position.
     *
     * @return the projected list, or an error when the input cannot be identified as an old list without hiding malformed data
     */
    private static <T> DataResult<List<T>> project(DynamicOps<T> ops, List<T> raw, List<ModuleConfig<?>> defaults,
          Set<ResourceLocation> obsoleteNames, Codec<List<ModuleConfig<?>>> nativeCodec, boolean temporalAttackSpeed,
          boolean kineticShotInterval, int installedCount) {
        DataResult<T> encodedDefaults = nativeCodec.encodeStart(ops, defaults);
        if (encodedDefaults.result().isEmpty()) {
            return DataResult.error(() -> "Could not serialize the native module config defaults");
        }
        DataResult<List<T>> defaultListResult = rawList(ops, encodedDefaults.result().get());
        if (defaultListResult.result().isEmpty() || defaultListResult.result().get().size() != defaults.size()) {
            return DataResult.error(() -> "Native module config defaults are not a list of the declared size");
        }
        List<T> defaultElements = defaultListResult.result().get();
        Map<ResourceLocation, T> retained = new LinkedHashMap<>(defaults.size());
        Set<ResourceLocation> seenObsolete = new HashSet<>(obsoleteNames.size());
        for (T element : raw) {
            ResourceLocation name = configName(ops, element);
            if (name == null) {
                return DataResult.error(() -> "Armory module config element has no readable config name");
            }
            if (find(defaults, name) != null) {
                if (retained.put(name, element) != null) {
                    return DataResult.error(() -> "Duplicate Armory module config entry " + name);
                }
            } else if (obsoleteNames.contains(name)) {
                if (!seenObsolete.add(name)) {
                    return DataResult.error(() -> "Duplicate obsolete Armory module config entry " + name);
                }
            } else {
                //Only the exact obsolete names are removed; an unknown name is corruption, not a wildcard deletion.
                return DataResult.error(() -> "Unknown Armory module config entry " + name);
            }
        }
        List<T> projected = new ArrayList<>(defaults.size());
        for (int index = 0; index < defaults.size(); index++) {
            T stored = retained.get(defaults.get(index).name());
            projected.add(stored == null ? defaultElements.get(index) : stored);
        }
        return DataResult.success(applyValueAliases(ops, projected, defaults, temporalAttackSpeed, kineticShotInterval, installedCount));
    }

    /**
     * Rewrites only exact retired enum values on the matching unit and config name.
     *
     * <p>The list elements are matched by declared name and the caller's exact module id, so only its temporal
     * {@code attack_speed_bonus} or kinetic {@code kinetic_shot_interval} value can be rewritten. Every other entry
     * field and only replaces {@code value}; a stored value that is not one of the exact removed names, including unknown,
     * malformed, wrong-typed or duplicated data, is handed to the native codec unchanged so it still fails there instead of
     * being defaulted away. A removed name that the installed count never accepted is likewise left untouched, so it stays the
     * native strict error. The rewrite is identity-preserving: the very same list instance is returned when nothing matched.
     *
     * @param temporalAttackSpeed whether the unit owning this codec declares the temporal attack speed config
     * @param kineticShotInterval whether the unit owning this codec declares the kinetic firing rate config
     * @param installedCount      number of installed units this codec was requested for
     *
     * @return the migrated list, or the given list when no exact removed value was found
     */
    private static <T> List<T> applyValueAliases(DynamicOps<T> ops, List<T> raw, List<ModuleConfig<?>> defaults,
          boolean temporalAttackSpeed, boolean kineticShotInterval, int installedCount) {
        if ((!temporalAttackSpeed && !kineticShotInterval) || raw.size() != defaults.size()) {
            return raw;
        }
        List<T> migrated = null;
        for (int index = 0; index < raw.size(); index++) {
            ResourceLocation name = defaults.get(index).name();
            boolean temporal = temporalAttackSpeed && ATTACK_SPEED_BONUS.equals(name);
            boolean kinetic = kineticShotInterval && KINETIC_SHOT_INTERVAL.equals(name);
            if (!temporal && !kinetic) {
                continue;
            }
            T replaced = aliasValue(ops, raw.get(index), temporal ? TEMPORAL_ATTACK_SPEED_ALIASES : KINETIC_RATE_ALIASES,
                  temporal, installedCount);
            if (replaced == null) {
                continue;
            }
            if (migrated == null) {
                migrated = new ArrayList<>(raw);
            }
            migrated.set(index, replaced);
        }
        return migrated == null ? raw : migrated;
    }

    /**
     * {@return the element with its exact retired enum value rewritten, or {@code null} when unchanged}.
     *
     * <p>{@link MapLike} is read-only, so the entry is rebuilt through {@link DynamicOps#createMap} from its own
     * {@link MapLike#entries()}, replacing only the {@code value} pair with the migrated string. Every other entry field is
     * therefore preserved verbatim.
     *
     * @param installedCount installed count of the weapon, used so a removed value that the count never accepted is not rescued
     */
    private static <T> T aliasValue(DynamicOps<T> ops, T element, Map<String, String> aliases, boolean temporal,
          int installedCount) {
        DataResult<MapLike<T>> mapResult = ops.getMap(element);
        if (mapResult.result().isEmpty()) {
            return null;
        }
        MapLike<T> map = mapResult.result().get();
        T valueTag = map.get(SerializationConstants.VALUE);
        if (valueTag == null) {
            return null;
        }
        //A missing or non-string value is not one of the exact removed names and stays a native error.
        String storedValue = ops.getStringValue(valueTag).result().orElse(null);
        String migratedValue = storedValue == null ? null : aliases.get(storedValue);
        if (migratedValue == null || (temporal && !wasHistoricallyValid(storedValue, installedCount))) {
            return null;
        }
        T replacement = ops.createString(migratedValue);
        T valueKey = ops.createString(SerializationConstants.VALUE);
        List<Pair<T, T>> entries = new ArrayList<>();
        boolean replaced = false;
        for (Pair<T, T> entry : map.entries().toList()) {
            if (!replaced && entry.getFirst().equals(valueKey)) {
                entries.add(Pair.of(entry.getFirst(), replacement));
                replaced = true;
            } else {
                entries.add(entry);
            }
        }
        if (!replaced) {
            //A map without the exact declared value key is not the shape this migration may rewrite.
            return null;
        }
        return ops.createMap(entries.stream());
    }

    /**
     * {@return whether a removed temporal attack speed name was ever a value the given installed count could hold}.
     *
     * <p>The old caps were {@code 0.8 / 1.6 / 2.4} for 1/2/3 units, so {@code 0.4} was selectable for every count and
     * {@code 1.2} only from {@link #LEGACY_1_2_MINIMUM_COUNT} upwards. A one-unit save that carries {@code 1.2} was already
     * corrupt under the old enum, so it is not migrated and keeps failing strictly instead of being floored to {@code 0.8}.
     */
    private static boolean wasHistoricallyValid(String removedValue, int installedCount) {
        if (!"attack_speed_1_2".equals(removedValue)) {
            return true;
        }
        return installedCount >= LEGACY_1_2_MINIMUM_COUNT;
    }

    private static <T> ResourceLocation configName(DynamicOps<T> ops, T element) {
        DataResult<MapLike<T>> mapResult = ops.getMap(element);
        if (mapResult.result().isEmpty()) {
            return null;
        }
        T nameTag = mapResult.result().get().get(SerializationConstants.NAME);
        if (nameTag == null) {
            return null;
        }
        String encodedName = ops.getStringValue(nameTag).result().orElse(null);
        if (encodedName == null) {
            return null;
        }
        ResourceLocation name = ResourceLocation.tryParse(encodedName);
        if (name == null) {
            return null;
        }
        //Mirror ModuleConfig.baseCodec's legacy namespace rewrite for the native enabled config.
        return "minecraft".equals(name.getNamespace())
              ? ResourceLocation.fromNamespaceAndPath(MekanismAPI.MEKANISM_MODID, name.getPath())
              : name;
    }

    private static ModuleConfig<?> find(List<ModuleConfig<?>> configs, ResourceLocation name) {
        for (ModuleConfig<?> config : configs) {
            if (config.name().equals(name)) {
                return config;
            }
        }
        return null;
    }
}
