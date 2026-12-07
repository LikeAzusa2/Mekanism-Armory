package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import java.util.List;
import mekanism.api.gear.IModule;
import mekanism.api.gear.IModuleHelper;
import mekanism.common.registration.impl.ModuleRegistryObject;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * Native registration and worn-armor accessors of the eight Omega suit units.
 *
 * <p>Every registration uses the shared {@link ArmoryModules#MODULES} deferred register and the corresponding item holder in
 * {@link ArmoryOmegaItems}. The enabled switch remains native and default-enabled; all unit-specific configs are appended by
 * {@link OmegaModule#addTuningConfigs}. This class only declares the holders and reads installed modules; it never ticks or
 * applies gameplay effects.
 *
 * <p>The canonical kind type is {@link OmegaModule.Kind}. The nested {@link Kind} at the bottom of this class is a thin
 * compatibility alias for concurrently written defense/ability callers that import the kind from the registry; both kinds
 * describe the same eight values and all accessors accept either.
 */
public final class ArmoryOmegaModules {

    public static final ModuleRegistryObject<OmegaModule> EVENT_HORIZON_UNIT = ArmoryModules.MODULES.register(
          OmegaModule.Kind.EVENT_HORIZON.moduleId(), module -> new OmegaModule(module, OmegaModule.Kind.EVENT_HORIZON),
          () -> ArmoryOmegaItems.EVENT_HORIZON_UNIT,
          builder -> OmegaModule.addTuningConfigs(builder, OmegaModule.Kind.EVENT_HORIZON));

    public static final ModuleRegistryObject<OmegaModule> PHASE_ISOLATION_UNIT = ArmoryModules.MODULES.register(
          OmegaModule.Kind.PHASE_ISOLATION.moduleId(), module -> new OmegaModule(module, OmegaModule.Kind.PHASE_ISOLATION),
          () -> ArmoryOmegaItems.PHASE_ISOLATION_UNIT,
          builder -> OmegaModule.addTuningConfigs(builder, OmegaModule.Kind.PHASE_ISOLATION));

    public static final ModuleRegistryObject<OmegaModule> CONTINUITY_ANCHOR_UNIT = ArmoryModules.MODULES.register(
          OmegaModule.Kind.CONTINUITY_ANCHOR.moduleId(), module -> new OmegaModule(module, OmegaModule.Kind.CONTINUITY_ANCHOR),
          () -> ArmoryOmegaItems.CONTINUITY_ANCHOR_UNIT,
          builder -> OmegaModule.addTuningConfigs(builder, OmegaModule.Kind.CONTINUITY_ANCHOR));

    public static final ModuleRegistryObject<OmegaModule> INERTIAL_LOCK_UNIT = ArmoryModules.MODULES.register(
          OmegaModule.Kind.INERTIAL_LOCK.moduleId(), module -> new OmegaModule(module, OmegaModule.Kind.INERTIAL_LOCK),
          () -> ArmoryOmegaItems.INERTIAL_LOCK_UNIT,
          builder -> OmegaModule.addTuningConfigs(builder, OmegaModule.Kind.INERTIAL_LOCK));

    public static final ModuleRegistryObject<OmegaModule> VECTOR_FOLD_UNIT = ArmoryModules.MODULES.register(
          OmegaModule.Kind.VECTOR_FOLD.moduleId(), module -> new OmegaModule(module, OmegaModule.Kind.VECTOR_FOLD),
          () -> ArmoryOmegaItems.VECTOR_FOLD_UNIT,
          builder -> OmegaModule.addTuningConfigs(builder, OmegaModule.Kind.VECTOR_FOLD));

    public static final ModuleRegistryObject<OmegaModule> TACTICAL_ANALYSIS_UNIT = ArmoryModules.MODULES.register(
          OmegaModule.Kind.TACTICAL_ANALYSIS.moduleId(), module -> new OmegaModule(module, OmegaModule.Kind.TACTICAL_ANALYSIS),
          () -> ArmoryOmegaItems.TACTICAL_ANALYSIS_UNIT,
          builder -> OmegaModule.addTuningConfigs(builder, OmegaModule.Kind.TACTICAL_ANALYSIS));

    public static final ModuleRegistryObject<OmegaModule> FIRE_CONTROL_SERVO_UNIT = ArmoryModules.MODULES.register(
          OmegaModule.Kind.FIRE_CONTROL_SERVO.moduleId(), module -> new OmegaModule(module, OmegaModule.Kind.FIRE_CONTROL_SERVO),
          () -> ArmoryOmegaItems.FIRE_CONTROL_SERVO_UNIT,
          builder -> OmegaModule.addTuningConfigs(builder, OmegaModule.Kind.FIRE_CONTROL_SERVO));

    public static final ModuleRegistryObject<OmegaModule> RESONANT_FEED_UNIT = ArmoryModules.MODULES.register(
          OmegaModule.Kind.RESONANT_FEED.moduleId(), module -> new OmegaModule(module, OmegaModule.Kind.RESONANT_FEED),
          () -> ArmoryOmegaItems.RESONANT_FEED_UNIT,
          builder -> OmegaModule.addTuningConfigs(builder, OmegaModule.Kind.RESONANT_FEED));

    private static final List<ModuleRegistryObject<OmegaModule>> ALL = List.of(
          EVENT_HORIZON_UNIT,
          PHASE_ISOLATION_UNIT,
          CONTINUITY_ANCHOR_UNIT,
          INERTIAL_LOCK_UNIT,
          VECTOR_FOLD_UNIT,
          TACTICAL_ANALYSIS_UNIT,
          FIRE_CONTROL_SERVO_UNIT,
          RESONANT_FEED_UNIT);

    private ArmoryOmegaModules() {
    }

    /**
     * Forces initialization of every deferred Omega module registration. The mod entry point calls this before the shared
     * module deferred register is attached, exactly like the existing module registries.
     */
    public static void register() {
        //Reading the list forces this class and all eight holder initializers.
        ALL.size();
    }

    /**
     * {@return all eight Omega module holders in registration order}.
     */
    public static List<ModuleRegistryObject<OmegaModule>> all() {
        return ALL;
    }

    /**
     * {@return the Omega module holders whose kind belongs to the given armor slot}.
     */
    public static List<ModuleRegistryObject<OmegaModule>> forSlot(EquipmentSlot slot) {
        return ALL.stream().filter(holder -> kind(holder).slot() == slot).toList();
    }

    /**
     * {@return the registry holder of a canonical Omega kind}.
     */
    public static ModuleRegistryObject<OmegaModule> module(OmegaModule.Kind kind) {
        return switch (kind) {
            case EVENT_HORIZON -> EVENT_HORIZON_UNIT;
            case PHASE_ISOLATION -> PHASE_ISOLATION_UNIT;
            case CONTINUITY_ANCHOR -> CONTINUITY_ANCHOR_UNIT;
            case INERTIAL_LOCK -> INERTIAL_LOCK_UNIT;
            case VECTOR_FOLD -> VECTOR_FOLD_UNIT;
            case TACTICAL_ANALYSIS -> TACTICAL_ANALYSIS_UNIT;
            case FIRE_CONTROL_SERVO -> FIRE_CONTROL_SERVO_UNIT;
            case RESONANT_FEED -> RESONANT_FEED_UNIT;
        };
    }

    /**
     * {@return the registry holder of the compatibility kind}.
     */
    public static ModuleRegistryObject<OmegaModule> module(Kind kind) {
        return module(kind.canonical());
    }

    /**
     * Gets the installed module of the given kind on the wearer's matching Omega armor piece.
     *
     * <p>Only the exact worn item in {@link OmegaModule.Kind#slot()} is inspected. The item must be an
     * {@link OmegaArmorItem}, pass {@link OmegaArmorItem#isOmega(ItemStack)}, and have the armor type belonging to that exact
     * slot; a native MekaSuit piece, the wrong Omega piece or an Omega piece merely carried in the inventory never resolves.
     * No full set is required. Disabled modules are returned as installed.
     *
     * @param entity wearer, or {@code null}
     * @param kind   Omega module kind
     *
     * @return installed module including disabled state, or {@code null}
     */
    @Nullable
    public static IModule<OmegaModule> installed(@Nullable LivingEntity entity, OmegaModule.Kind kind) {
        if (entity == null) {
            return null;
        }
        ItemStack stack = entity.getItemBySlot(kind.slot());
        if (!(stack.getItem() instanceof OmegaArmorItem armor) || !OmegaArmorItem.isOmega(stack)
              || armor.getType().getSlot() != kind.slot()) {
            return null;
        }
        return IModuleHelper.INSTANCE.getModule(stack, module(kind));
    }

    /**
     * Compatibility overload of {@link #installed(LivingEntity, OmegaModule.Kind)}.
     */
    @Nullable
    public static IModule<OmegaModule> installed(@Nullable LivingEntity entity, Kind kind) {
        return installed(entity, kind.canonical());
    }

    /**
     * {@return whether the matching worn Omega piece has an enabled module of the given kind}.
     */
    public static boolean enabled(@Nullable LivingEntity entity, OmegaModule.Kind kind) {
        IModule<OmegaModule> module = installed(entity, kind);
        return module != null && module.isEnabled();
    }

    /**
     * Compatibility overload of {@link #enabled(LivingEntity, OmegaModule.Kind)}.
     */
    public static boolean enabled(@Nullable LivingEntity entity, Kind kind) {
        return enabled(entity, kind.canonical());
    }

    /**
     * Gets a selected absolute number from the matching worn Omega module. Unknown keys fail explicitly; a known key with no
     * matching worn or installed module, or on a disabled module, is inert and returns zero.
     *
     * @param entity wearer, or {@code null}
     * @param kind   Omega module kind
     * @param key    numeric config path
     */
    public static double number(@Nullable LivingEntity entity, OmegaModule.Kind kind, String key) {
        kind.requireNumericKey(key);
        IModule<OmegaModule> module = installed(entity, kind);
        return module != null && module.isEnabled() ? module.getCustomInstance().number(key) : 0.0D;
    }

    /**
     * Compatibility overload of {@link #number(LivingEntity, OmegaModule.Kind, String)}.
     */
    public static double number(@Nullable LivingEntity entity, Kind kind, String key) {
        return number(entity, kind.canonical(), key);
    }

    /**
     * Gets a selected boolean from the matching worn Omega module. Unknown keys fail explicitly; a known key with no matching
     * worn or installed module, or on a disabled module, is inert and returns false.
     *
     * @param entity wearer, or {@code null}
     * @param kind   Omega module kind
     * @param key    boolean config path
     */
    public static boolean flag(@Nullable LivingEntity entity, OmegaModule.Kind kind, String key) {
        kind.requireBooleanKey(key);
        IModule<OmegaModule> module = installed(entity, kind);
        return module != null && module.isEnabled() && module.getCustomInstance().flag(key);
    }

    /**
     * Compatibility overload of {@link #flag(LivingEntity, OmegaModule.Kind, String)}.
     */
    public static boolean flag(@Nullable LivingEntity entity, Kind kind, String key) {
        return flag(entity, kind.canonical(), key);
    }

    private static OmegaModule.Kind kind(ModuleRegistryObject<OmegaModule> holder) {
        if (holder == EVENT_HORIZON_UNIT) {
            return OmegaModule.Kind.EVENT_HORIZON;
        } else if (holder == PHASE_ISOLATION_UNIT) {
            return OmegaModule.Kind.PHASE_ISOLATION;
        } else if (holder == CONTINUITY_ANCHOR_UNIT) {
            return OmegaModule.Kind.CONTINUITY_ANCHOR;
        } else if (holder == INERTIAL_LOCK_UNIT) {
            return OmegaModule.Kind.INERTIAL_LOCK;
        } else if (holder == VECTOR_FOLD_UNIT) {
            return OmegaModule.Kind.VECTOR_FOLD;
        } else if (holder == TACTICAL_ANALYSIS_UNIT) {
            return OmegaModule.Kind.TACTICAL_ANALYSIS;
        } else if (holder == FIRE_CONTROL_SERVO_UNIT) {
            return OmegaModule.Kind.FIRE_CONTROL_SERVO;
        } else if (holder == RESONANT_FEED_UNIT) {
            return OmegaModule.Kind.RESONANT_FEED;
        }
        throw new IllegalStateException("Unknown Omega module " + holder);
    }

    /**
     * Compatibility alias for concurrently written callers that import the kind from this registry. The canonical kind and
     * all config behavior live in {@link OmegaModule.Kind}; this alias only forwards slot, stack-size and module-id queries.
     */
    public enum Kind {
        EVENT_HORIZON(OmegaModule.Kind.EVENT_HORIZON),
        PHASE_ISOLATION(OmegaModule.Kind.PHASE_ISOLATION),
        CONTINUITY_ANCHOR(OmegaModule.Kind.CONTINUITY_ANCHOR),
        INERTIAL_LOCK(OmegaModule.Kind.INERTIAL_LOCK),
        VECTOR_FOLD(OmegaModule.Kind.VECTOR_FOLD),
        TACTICAL_ANALYSIS(OmegaModule.Kind.TACTICAL_ANALYSIS),
        FIRE_CONTROL_SERVO(OmegaModule.Kind.FIRE_CONTROL_SERVO),
        RESONANT_FEED(OmegaModule.Kind.RESONANT_FEED);

        private final OmegaModule.Kind canonical;

        Kind(OmegaModule.Kind canonical) {
            this.canonical = canonical;
        }

        /**
         * {@return the canonical kind used by the module config API}.
         */
        public OmegaModule.Kind canonical() {
            return canonical;
        }

        public String moduleId() {
            return canonical.moduleId();
        }

        public EquipmentSlot slot() {
            return canonical.slot();
        }

        public int maxStackSize() {
            return canonical.maxStackSize();
        }
    }
}
