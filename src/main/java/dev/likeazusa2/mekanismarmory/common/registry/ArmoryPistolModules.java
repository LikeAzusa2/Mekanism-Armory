package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.module.PistolModule;
import mekanism.common.registration.impl.ModuleRegistryObject;

public final class ArmoryPistolModules {
    public static final ModuleRegistryObject<PistolModule> RAPID_ACQUISITION = ArmoryModules.MODULES.register(
          "rapid_acquisition_unit", module -> new PistolModule(module, PistolModule.TIME), () -> ArmoryPistolItems.RAPID_ACQUISITION,
          builder -> PistolModule.configure(builder, PistolModule.TIME, PistolModule.Time.TICKS_4));
    public static final ModuleRegistryObject<PistolModule> WIDE_SCAN = ArmoryModules.MODULES.register(
          "wide_scan_unit", module -> new PistolModule(module, PistolModule.ANGLE), () -> ArmoryPistolItems.WIDE_SCAN,
          PistolModule::configureWideScan);
    public static final ModuleRegistryObject<PistolModule> PULSE_AMPLIFICATION = ArmoryModules.MODULES.register(
          "pulse_amplification_unit", module -> new PistolModule(module, PistolModule.DAMAGE), () -> ArmoryPistolItems.PULSE_AMPLIFICATION,
          builder -> PistolModule.configure(builder, PistolModule.DAMAGE, PistolModule.Damage.DAMAGE_6));

    private ArmoryPistolModules() {
    }
}
