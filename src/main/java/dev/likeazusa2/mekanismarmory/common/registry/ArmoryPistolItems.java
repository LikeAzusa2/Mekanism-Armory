package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.StarPulse;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.item.PistolMagazineItem;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolState;
import mekanism.api.functions.ConstantPredicates;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.energy.ComponentBackedNoClampEnergyContainer;
import mekanism.common.attachments.containers.energy.EnergyContainersBuilder;
import mekanism.common.capabilities.energy.BasicEnergyContainer;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.gear.shared.ModuleEnergyUnit;
import mekanism.common.item.ItemModule;
import mekanism.common.registration.impl.ItemRegistryObject;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Rarity;
import net.neoforged.neoforge.registries.DeferredHolder;

public final class ArmoryPistolItems {
    public static final ItemRegistryObject<MekaPistolItem> MEKA_PISTOL = ArmoryItems.ITEMS.registerUnburnable("meka_pistol", MekaPistolItem::new)
          .addAttachedContainerCapabilities(ContainerType.ENERGY, () -> EnergyContainersBuilder.builder()
                .addContainer((type, stack, index) -> new ComponentBackedNoClampEnergyContainer(stack, index,
                      BasicEnergyContainer.manualOnly, ConstantPredicates.alwaysTrue(),
                      () -> ModuleEnergyUnit.getChargeRate(stack, MekanismConfig.gear.mekaToolBaseChargeRate),
                      () -> ModuleEnergyUnit.getEnergyCapacity(stack, MekanismConfig.gear.mekaToolBaseEnergyCapacity)))
                .build(), MekanismConfig.gear);
    public static final ItemRegistryObject<ItemModule> RAPID_ACQUISITION =
          ArmoryItems.ITEMS.registerModule(ArmoryPistolModules.RAPID_ACQUISITION, Rarity.UNCOMMON);
    public static final ItemRegistryObject<ItemModule> WIDE_SCAN =
          ArmoryItems.ITEMS.registerModule(ArmoryPistolModules.WIDE_SCAN, Rarity.RARE);
    public static final ItemRegistryObject<ItemModule> PULSE_AMPLIFICATION =
          ArmoryItems.ITEMS.registerModule(ArmoryPistolModules.PULSE_AMPLIFICATION, Rarity.EPIC);
    public static final ItemRegistryObject<PistolMagazineItem> STAR_MAGAZINE =
          ArmoryItems.ITEMS.registerUnburnable("magazine_star", PistolMagazineItem::new);
    public static final ItemRegistryObject<Item> STAR_PULSE = ArmoryItems.ITEMS.registerUnburnable("round_star_pulse", Item::new);

    public static final DeferredHolder<EntityType<?>, EntityType<StarPulse>> PULSE =
          ArmoryGunEntities.ENTITIES.register("star_pulse", () -> EntityType.Builder.<StarPulse>of(StarPulse::new, MobCategory.MISC)
                .sized(.1F, .1F).noSave().noSummon().clientTrackingRange(6).updateInterval(1)
                .build(MekanismArmory.id("star_pulse").toString()));

    private ArmoryPistolItems() {
    }

    public static void register() {
        PistolState.register();
    }
}
