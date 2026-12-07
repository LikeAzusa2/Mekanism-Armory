package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.combat.GravitationalConfinementCombat;
import dev.likeazusa2.mekanismarmory.common.module.AntimatterExecutionUnit;
import dev.likeazusa2.mekanismarmory.common.module.AtomicDisintegrationUnit;
import dev.likeazusa2.mekanismarmory.common.module.ChainFissionUnit;
import dev.likeazusa2.mekanismarmory.common.module.GravitationalConfinementUnit;
import dev.likeazusa2.mekanismarmory.common.module.NuclearDamageUnit;
import dev.likeazusa2.mekanismarmory.common.module.PhaseBreakerUnit;
import dev.likeazusa2.mekanismarmory.common.module.PhasePenetrationUnit;
import dev.likeazusa2.mekanismarmory.common.module.QuantumJudgmentUnit;
import dev.likeazusa2.mekanismarmory.common.module.TemporalOverdriveUnit;
import mekanism.api.gear.config.ModuleBooleanConfig;
import mekanism.common.registration.impl.ModuleDeferredRegister;
import mekanism.common.registration.impl.ModuleRegistryObject;

/**
 * Native module registration of the Armory units.
 *
 * <p>The eight established units keep their original registration order: the native enabled switch is registered first,
 * and each unit then registers only its unit specific tuning controls, in their original relative order. The Gravitational
 * Confinement Unit keeps {@code confinement_range} directly behind the enabled switch. The former shared
 * {@code effect_multiplier} config has been removed entirely and must not be reintroduced, neither visibly nor hidden.
 * The native module config list codec is position based, so keeping the remaining order stable preserves the readable part
 * of an older saved weapon config list; the dedicated save-data migration drops the retired multiplier entry.
 *
 * <p>The Quantum Judgment Unit keeps only the native enabled switch plus the three target filters and its fixed ability.
 */
public final class ArmoryModules {
    public static final ModuleDeferredRegister MODULES = new ModuleDeferredRegister(MekanismArmory.MOD_ID);

    public static final ModuleRegistryObject<AtomicDisintegrationUnit> ATOMIC_DISINTEGRATION_UNIT = MODULES.register(
          "atomic_disintegration_unit", AtomicDisintegrationUnit::new, () -> ArmoryItems.MODULE_ATOMIC_DISINTEGRATION_UNIT,
          builder -> AtomicDisintegrationUnit.addTuningConfigs(
                builder.maxStackSize(AtomicDisintegrationUnit.MAX_STACK_SIZE)));

    public static final ModuleRegistryObject<PhaseBreakerUnit> PHASE_BREAKER_UNIT = MODULES.register(
          "phase_breaker_unit", PhaseBreakerUnit::new, () -> ArmoryItems.MODULE_PHASE_BREAKER_UNIT,
          builder -> PhaseBreakerUnit.addTuningConfigs(builder.maxStackSize(PhaseBreakerUnit.MAX_STACK_SIZE)));

    public static final ModuleRegistryObject<PhasePenetrationUnit> PHASE_PENETRATION_UNIT = MODULES.register(
          "phase_penetration_unit", PhasePenetrationUnit::new, () -> ArmoryItems.MODULE_PHASE_PENETRATION_UNIT,
          builder -> PhasePenetrationUnit.addTuningConfigs(builder.maxStackSize(PhasePenetrationUnit.MAX_STACK_SIZE)));

    public static final ModuleRegistryObject<TemporalOverdriveUnit> TEMPORAL_OVERDRIVE_UNIT = MODULES.register(
          "temporal_overdrive_unit", TemporalOverdriveUnit::new, () -> ArmoryItems.MODULE_TEMPORAL_OVERDRIVE_UNIT,
          builder -> TemporalOverdriveUnit.addTuningConfigs(builder.maxStackSize(TemporalOverdriveUnit.MAX_STACK_SIZE)));

    public static final ModuleRegistryObject<NuclearDamageUnit> NUCLEAR_DAMAGE_UNIT = MODULES.register(
          "nuclear_damage_unit", NuclearDamageUnit::new, () -> ArmoryItems.MODULE_NUCLEAR_DAMAGE_UNIT,
          builder -> NuclearDamageUnit.addTuningConfigs(builder.maxStackSize(NuclearDamageUnit.MAX_STACK_SIZE)));

    public static final ModuleRegistryObject<AntimatterExecutionUnit> ANTIMATTER_EXECUTION_UNIT = MODULES.register(
          "antimatter_execution_unit", AntimatterExecutionUnit::new, () -> ArmoryItems.MODULE_ANTIMATTER_EXECUTION_UNIT,
          builder -> AntimatterExecutionUnit.addTuningConfigs(builder.maxStackSize(AntimatterExecutionUnit.MAX_STACK_SIZE)));

    public static final ModuleRegistryObject<ChainFissionUnit> CHAIN_FISSION_UNIT = MODULES.register(
          "chain_fission_unit", ChainFissionUnit::new, () -> ArmoryItems.MODULE_CHAIN_FISSION_UNIT,
          builder -> ChainFissionUnit.addTuningConfigs(builder.maxStackSize(ChainFissionUnit.MAX_STACK_SIZE)));

    public static final ModuleRegistryObject<GravitationalConfinementUnit> GRAVITATIONAL_CONFINEMENT_UNIT = MODULES.register(
          "gravitational_confinement_unit", GravitationalConfinementUnit::new, () -> ArmoryItems.MODULE_GRAVITATIONAL_CONFINEMENT_UNIT,
          builder -> GravitationalConfinementUnit.addTuningConfigs(
                builder.maxStackSize(GravitationalConfinementUnit.MAX_STACK_SIZE)
                      .addInstalledCountConfig(GravitationalConfinementCombat::rangeConfig,
                            GravitationalConfinementCombat::rangeConfigCodec,
                            GravitationalConfinementCombat::rangeConfigStreamCodec)));

    public static final ModuleRegistryObject<QuantumJudgmentUnit> QUANTUM_JUDGMENT_UNIT = MODULES.register(
          "quantum_judgment_unit", QuantumJudgmentUnit::new, () -> ArmoryItems.MODULE_QUANTUM_JUDGMENT_UNIT,
          builder -> builder.maxStackSize(QuantumJudgmentUnit.MAX_STACK_SIZE)
                .addConfig(ModuleBooleanConfig.create(QuantumJudgmentUnit.TARGET_HOSTILE, true))
                .addConfig(ModuleBooleanConfig.create(QuantumJudgmentUnit.TARGET_NEUTRAL, false))
                .addConfig(ModuleBooleanConfig.create(QuantumJudgmentUnit.TARGET_FRIENDLY, false)));

    private ArmoryModules() {
    }
}