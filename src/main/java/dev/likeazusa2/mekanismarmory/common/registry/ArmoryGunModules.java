package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.module.ChemicalSprayingUnit;
import dev.likeazusa2.mekanismarmory.common.module.KineticFiringUnit;
import dev.likeazusa2.mekanismarmory.common.module.LaserAmplificationUnit;
import dev.likeazusa2.mekanismarmory.common.module.RadiationProjectionUnit;
import mekanism.common.registration.impl.ModuleRegistryObject;

/**
 * Native module registration of the four Meka-Rifle units.
 *
 * <p>The four units are appended to the existing {@link ArmoryModules#MODULES} deferred register after the sword units, so
 * the registration order of the established sword modules is untouched. Every unit keeps the native enabled switch first
 * (default enabled, still editable), then only its own installed-count tuning configs in the fixed order documented in
 * {@code foundations/modules-api.md}; there is no {@code noDisable()} and no generic multiplier or power config.
 *
 * <p>The suppliers are the {@link ArmoryGunItems} module <em>item</em> holders, so the native module item id is
 * {@code mekanismarmory:module_<module id>}. This class only declares the holders; nothing here runs during registration.
 */
public final class ArmoryGunModules {

    /**
     * Laser Amplification Unit, {@code mekanismarmory:laser_amplification_unit}.
     */
    public static final ModuleRegistryObject<LaserAmplificationUnit> LASER_AMPLIFICATION_UNIT = ArmoryModules.MODULES.register(
          "laser_amplification_unit", LaserAmplificationUnit::new, () -> ArmoryGunItems.LASER_AMPLIFICATION_UNIT,
          builder -> LaserAmplificationUnit.addTuningConfigs(builder.maxStackSize(LaserAmplificationUnit.MAX_STACK_SIZE)));

    /**
     * Radiation Projection Unit, {@code mekanismarmory:radiation_projection_unit}.
     */
    public static final ModuleRegistryObject<RadiationProjectionUnit> RADIATION_PROJECTION_UNIT = ArmoryModules.MODULES.register(
          "radiation_projection_unit", RadiationProjectionUnit::new, () -> ArmoryGunItems.RADIATION_PROJECTION_UNIT,
          builder -> RadiationProjectionUnit.addTuningConfigs(builder.maxStackSize(RadiationProjectionUnit.MAX_STACK_SIZE)));

    /**
     * Kinetic Firing Unit, {@code mekanismarmory:kinetic_firing_unit}.
     */
    public static final ModuleRegistryObject<KineticFiringUnit> KINETIC_FIRING_UNIT = ArmoryModules.MODULES.register(
          "kinetic_firing_unit", KineticFiringUnit::new, () -> ArmoryGunItems.KINETIC_FIRING_UNIT,
          builder -> KineticFiringUnit.addTuningConfigs(builder.maxStackSize(KineticFiringUnit.MAX_STACK_SIZE)));

    /**
     * Chemical Spraying Unit, {@code mekanismarmory:chemical_spraying_unit}.
     */
    public static final ModuleRegistryObject<ChemicalSprayingUnit> CHEMICAL_SPRAYING_UNIT = ArmoryModules.MODULES.register(
          "chemical_spraying_unit", ChemicalSprayingUnit::new, () -> ArmoryGunItems.CHEMICAL_SPRAYING_UNIT,
          builder -> ChemicalSprayingUnit.addTuningConfigs(builder.maxStackSize(ChemicalSprayingUnit.MAX_STACK_SIZE)));

    private ArmoryGunModules() {
    }

    /**
     * Static initialization hook. Reads all four holders so a caller can force this class and its deferred module
     * registrations to be initialized before the module deferred register is attached to the mod bus.
     */
    public static void register() {
        //Reading each holder keeps all four deferred registrations constructed in declaration order.
        laserModule();
        radiationModule();
        kineticModule();
        chemicalModule();
    }

    /**
     * {@return the laser amplification unit holder, never {@code null} once the class is initialized}
     */
    public static ModuleRegistryObject<LaserAmplificationUnit> laserModule() {
        return LASER_AMPLIFICATION_UNIT;
    }

    /**
     * {@return the radiation projection unit holder}
     */
    public static ModuleRegistryObject<RadiationProjectionUnit> radiationModule() {
        return RADIATION_PROJECTION_UNIT;
    }

    /**
     * {@return the kinetic firing unit holder}
     */
    public static ModuleRegistryObject<KineticFiringUnit> kineticModule() {
        return KINETIC_FIRING_UNIT;
    }

    /**
     * {@return the chemical spraying unit holder}
     */
    public static ModuleRegistryObject<ChemicalSprayingUnit> chemicalModule() {
        return CHEMICAL_SPRAYING_UNIT;
    }
}
