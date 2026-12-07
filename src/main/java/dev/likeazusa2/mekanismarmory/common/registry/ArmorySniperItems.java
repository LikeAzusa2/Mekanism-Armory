package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperRoundItem;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import mekanism.api.functions.ConstantPredicates;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.energy.ComponentBackedNoClampEnergyContainer;
import mekanism.common.attachments.containers.energy.EnergyContainersBuilder;
import mekanism.common.capabilities.energy.BasicEnergyContainer;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.gear.shared.ModuleEnergyUnit;
import mekanism.common.item.ItemModule;
import mekanism.common.registration.impl.ItemRegistryObject;
import net.minecraft.world.item.Rarity;

public final class ArmorySniperItems {
    public static final ItemRegistryObject<MekaSniperItem> MEKA_SNIPER = ArmoryItems.ITEMS.registerUnburnable("meka_sniper", MekaSniperItem::new)
          .addAttachedContainerCapabilities(ContainerType.ENERGY, () -> EnergyContainersBuilder.builder()
                .addContainer((type, stack, index) -> new ComponentBackedNoClampEnergyContainer(stack, index,
                      BasicEnergyContainer.manualOnly, ConstantPredicates.alwaysTrue(),
                      () -> ModuleEnergyUnit.getChargeRate(stack, MekanismConfig.gear.mekaToolBaseChargeRate),
                      () -> ModuleEnergyUnit.getEnergyCapacity(stack, MekanismConfig.gear.mekaToolBaseEnergyCapacity)))
                .build(), MekanismConfig.gear);
    public static final ItemRegistryObject<SniperMagazineItem> MEKA_SNIPER_MAGAZINE =
          ArmoryItems.ITEMS.registerUnburnable("meka_sniper_magazine", SniperMagazineItem::new);
    public static final ItemRegistryObject<SniperRoundItem> STARPIERCER_ROUND =
          ArmoryItems.ITEMS.registerUnburnable("round_starpiercer", properties -> new SniperRoundItem(properties, SniperAmmoType.STARPIERCER));
    public static final ItemRegistryObject<SniperRoundItem> NULLPOINT_ROUND =
          ArmoryItems.ITEMS.registerUnburnable("round_nullpoint", properties -> new SniperRoundItem(properties.rarity(Rarity.EPIC), SniperAmmoType.NULLPOINT));
    public static final ItemRegistryObject<ItemModule> ELECTROMAGNETIC_ACCELERATION_UNIT =
          ArmoryItems.ITEMS.registerModule(ArmorySniperModules.ELECTROMAGNETIC_ACCELERATION_UNIT, Rarity.EPIC);

    private ArmorySniperItems() {
    }

    public static void register() {
        ArmorySniperModules.register();
        ArmorySniperData.register();
    }
}
