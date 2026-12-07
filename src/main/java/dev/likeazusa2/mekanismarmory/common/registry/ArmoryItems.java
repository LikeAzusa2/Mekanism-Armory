package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.item.MultiblockBuilderItem;
import mekanism.api.functions.ConstantPredicates;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.energy.ComponentBackedNoClampEnergyContainer;
import mekanism.common.attachments.containers.energy.EnergyContainersBuilder;
import mekanism.common.capabilities.energy.BasicEnergyContainer;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.gear.shared.ModuleEnergyUnit;
import mekanism.common.item.ItemModule;
import mekanism.common.registration.impl.ItemDeferredRegister;
import mekanism.common.registration.impl.ItemRegistryObject;
import net.minecraft.world.item.Rarity;

public final class ArmoryItems {
    public static final ItemDeferredRegister ITEMS = new ItemDeferredRegister(MekanismArmory.MOD_ID);

    public static final ItemRegistryObject<AtomicEdgeItem> ATOMIC_EDGE = ITEMS.registerUnburnable("atomic_edge", AtomicEdgeItem::new)
          .addAttachedContainerCapabilities(ContainerType.ENERGY, () -> EnergyContainersBuilder.builder()
                .addContainer((type, stack, index) -> new ComponentBackedNoClampEnergyContainer(stack, index,
                      BasicEnergyContainer.manualOnly, ConstantPredicates.alwaysTrue(),
                      () -> ModuleEnergyUnit.getChargeRate(stack, MekanismConfig.gear.mekaToolBaseChargeRate),
                      () -> ModuleEnergyUnit.getEnergyCapacity(stack, MekanismConfig.gear.mekaToolBaseEnergyCapacity)))
                .build(), MekanismConfig.gear);

    public static final ItemRegistryObject<ItemModule> MODULE_ATOMIC_DISINTEGRATION_UNIT = ITEMS.registerModule(ArmoryModules.ATOMIC_DISINTEGRATION_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<ItemModule> MODULE_PHASE_BREAKER_UNIT = ITEMS.registerModule(ArmoryModules.PHASE_BREAKER_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<ItemModule> MODULE_PHASE_PENETRATION_UNIT = ITEMS.registerModule(ArmoryModules.PHASE_PENETRATION_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<ItemModule> MODULE_TEMPORAL_OVERDRIVE_UNIT = ITEMS.registerModule(ArmoryModules.TEMPORAL_OVERDRIVE_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<ItemModule> MODULE_NUCLEAR_DAMAGE_UNIT = ITEMS.registerModule(ArmoryModules.NUCLEAR_DAMAGE_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<ItemModule> MODULE_ANTIMATTER_EXECUTION_UNIT = ITEMS.registerModule(ArmoryModules.ANTIMATTER_EXECUTION_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<ItemModule> MODULE_CHAIN_FISSION_UNIT = ITEMS.registerModule(ArmoryModules.CHAIN_FISSION_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<ItemModule> MODULE_GRAVITATIONAL_CONFINEMENT_UNIT = ITEMS.registerModule(ArmoryModules.GRAVITATIONAL_CONFINEMENT_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<ItemModule> MODULE_QUANTUM_JUDGMENT_UNIT = ITEMS.registerModule(ArmoryModules.QUANTUM_JUDGMENT_UNIT, Rarity.EPIC);

    public static final ItemRegistryObject<MultiblockBuilderItem> MULTIBLOCK_BUILDER = ITEMS.registerUnburnable("multiblock_builder", MultiblockBuilderItem::new);

    private ArmoryItems() {
    }
}
