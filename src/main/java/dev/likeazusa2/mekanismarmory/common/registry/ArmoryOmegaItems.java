package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import java.util.List;
import mekanism.api.functions.ConstantPredicates;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.energy.ComponentBackedNoClampEnergyContainer;
import mekanism.common.attachments.containers.energy.EnergyContainersBuilder;
import mekanism.common.capabilities.energy.BasicEnergyContainer;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.gear.shared.ModuleEnergyUnit;
import mekanism.common.item.ItemModule;
import mekanism.common.registration.impl.ItemRegistryObject;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Rarity;

/** Items share Armory's native deferred register and its attachment/capability lifecycle. */
public final class ArmoryOmegaItems {
    public static final ItemRegistryObject<OmegaArmorItem> OMEGA_HELMET = armor("meka_omega_helmet", ArmorItem.Type.HELMET);
    public static final ItemRegistryObject<OmegaArmorItem> OMEGA_BODYARMOR = armor("meka_omega_bodyarmor", ArmorItem.Type.CHESTPLATE);
    public static final ItemRegistryObject<OmegaArmorItem> OMEGA_LEGGINGS = armor("meka_omega_leggings", ArmorItem.Type.LEGGINGS);
    public static final ItemRegistryObject<OmegaArmorItem> OMEGA_BOOTS = armor("meka_omega_boots", ArmorItem.Type.BOOTS);

    public static final ItemRegistryObject<ItemModule> EVENT_HORIZON_UNIT = ArmoryItems.ITEMS.registerModule(ArmoryOmegaModules.EVENT_HORIZON_UNIT, Rarity.EPIC);
    public static final ItemRegistryObject<ItemModule> PHASE_ISOLATION_UNIT = ArmoryItems.ITEMS.registerModule(ArmoryOmegaModules.PHASE_ISOLATION_UNIT, Rarity.EPIC);
    public static final ItemRegistryObject<ItemModule> CONTINUITY_ANCHOR_UNIT = ArmoryItems.ITEMS.registerModule(ArmoryOmegaModules.CONTINUITY_ANCHOR_UNIT, Rarity.EPIC);
    public static final ItemRegistryObject<ItemModule> INERTIAL_LOCK_UNIT = ArmoryItems.ITEMS.registerModule(ArmoryOmegaModules.INERTIAL_LOCK_UNIT, Rarity.EPIC);
    public static final ItemRegistryObject<ItemModule> VECTOR_FOLD_UNIT = ArmoryItems.ITEMS.registerModule(ArmoryOmegaModules.VECTOR_FOLD_UNIT, Rarity.EPIC);
    public static final ItemRegistryObject<ItemModule> TACTICAL_ANALYSIS_UNIT = ArmoryItems.ITEMS.registerModule(ArmoryOmegaModules.TACTICAL_ANALYSIS_UNIT, Rarity.EPIC);
    public static final ItemRegistryObject<ItemModule> FIRE_CONTROL_SERVO_UNIT = ArmoryItems.ITEMS.registerModule(ArmoryOmegaModules.FIRE_CONTROL_SERVO_UNIT, Rarity.EPIC);
    public static final ItemRegistryObject<ItemModule> RESONANT_FEED_UNIT = ArmoryItems.ITEMS.registerModule(ArmoryOmegaModules.RESONANT_FEED_UNIT, Rarity.EPIC);

    public static final List<ItemRegistryObject<OmegaArmorItem>> ARMOR = List.of(OMEGA_HELMET, OMEGA_BODYARMOR, OMEGA_LEGGINGS, OMEGA_BOOTS);
    public static final List<ItemRegistryObject<ItemModule>> UNITS = List.of(EVENT_HORIZON_UNIT, PHASE_ISOLATION_UNIT,
          CONTINUITY_ANCHOR_UNIT, INERTIAL_LOCK_UNIT, VECTOR_FOLD_UNIT, TACTICAL_ANALYSIS_UNIT, FIRE_CONTROL_SERVO_UNIT, RESONANT_FEED_UNIT);

    private ArmoryOmegaItems() {
    }

    private static ItemRegistryObject<OmegaArmorItem> armor(String name, ArmorItem.Type type) {
        return ArmoryItems.ITEMS.registerUnburnable(name, properties -> new OmegaArmorItem(type, properties))
              .addAttachedContainerCapabilities(ContainerType.ENERGY, () -> EnergyContainersBuilder.builder()
                    .addContainer((containerType, stack, index) -> new ComponentBackedNoClampEnergyContainer(stack, index,
                          BasicEnergyContainer.manualOnly, ConstantPredicates.alwaysTrue(),
                          () -> ModuleEnergyUnit.getChargeRate(stack, () -> OmegaArmorItem.BASE_CHARGE),
                          () -> ModuleEnergyUnit.getEnergyCapacity(stack, () -> OmegaArmorItem.BASE_ENERGY)))
                    .build(), MekanismConfig.gear);
    }

    /** Called before the existing deferred registers are attached. */
    public static void register() {
        ArmoryOmegaData.register();
        ArmoryOmegaRecipes.register();
    }
}
