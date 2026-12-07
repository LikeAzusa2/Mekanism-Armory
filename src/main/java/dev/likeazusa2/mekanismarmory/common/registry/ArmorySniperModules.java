package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.module.ElectromagneticAccelerationUnit;
import mekanism.common.registration.impl.ModuleRegistryObject;

public final class ArmorySniperModules {
    public static final ModuleRegistryObject<ElectromagneticAccelerationUnit> ELECTROMAGNETIC_ACCELERATION_UNIT =
          ArmoryModules.MODULES.register("electromagnetic_acceleration_unit", ElectromagneticAccelerationUnit::new,
                () -> ArmorySniperItems.ELECTROMAGNETIC_ACCELERATION_UNIT,
                builder -> ElectromagneticAccelerationUnit.addTuningConfigs(builder.maxStackSize(ElectromagneticAccelerationUnit.MAX_STACK_SIZE)));

    private ArmorySniperModules() {
    }

    public static void register() {
    }
}
