package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMenu;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryTile;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryPrecisionProcessorTile;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryAmmunitionAssemblerTile;
import mekanism.api.Upgrade;
import mekanism.api.text.ILangEntry;
import mekanism.common.block.attribute.AttributeParticleFX;
import mekanism.common.block.prefab.BlockTile;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.item.ItemSlotsBuilder;
import mekanism.common.content.blocktype.Machine;
import mekanism.common.item.block.ItemBlockTooltip;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.registration.impl.BlockDeferredRegister;
import mekanism.common.registration.impl.BlockRegistryObject;
import mekanism.common.registration.impl.ContainerTypeDeferredRegister;
import mekanism.common.registration.impl.ContainerTypeRegistryObject;
import mekanism.common.registration.impl.TileEntityTypeDeferredRegister;
import mekanism.common.registration.impl.TileEntityTypeRegistryObject;
import mekanism.common.registries.MekanismSounds;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.capabilities.Capabilities;
import net.minecraft.world.level.block.SoundType;
import net.neoforged.bus.api.IEventBus;

/** All non-shared registry hooks for the industrial chain. */
public final class ArmoryIndustryRegistration {
    public static final BlockDeferredRegister BLOCKS = new BlockDeferredRegister(MekanismArmory.MOD_ID);
    public static final TileEntityTypeDeferredRegister TILES = new TileEntityTypeDeferredRegister(MekanismArmory.MOD_ID);
    public static final ContainerTypeDeferredRegister MENUS = new ContainerTypeDeferredRegister(MekanismArmory.MOD_ID);

    public static final Machine<ArmoryPrecisionProcessorTile> PRECISION_TYPE = Machine.MachineBuilder
          .createMachine(() -> ArmoryIndustryRegistration.PRECISION_TILE, description("precision_processor"))
          .withGui(() -> ArmoryIndustryRegistration.PRECISION_MENU)
          .withSound(MekanismSounds.PRECISION_SAWMILL)
          .withEnergyConfig(() -> 200L, () -> 80_000L)
          .withSideConfig(TransmissionType.ITEM, TransmissionType.ENERGY)
          .withSupportedUpgrades(Upgrade.SPEED, Upgrade.ENERGY, Upgrade.MUFFLING)
          .without(AttributeParticleFX.class).build();
    public static final Machine<ArmoryAmmunitionAssemblerTile> ASSEMBLER_TYPE = Machine.MachineBuilder
          .createMachine(() -> ArmoryIndustryRegistration.ASSEMBLER_TILE, description("ammunition_assembler"))
          .withGui(() -> ArmoryIndustryRegistration.ASSEMBLER_MENU)
          .withSound(MekanismSounds.COMBINER)
          .withEnergyConfig(() -> 400L, () -> 160_000L)
          .withSideConfig(TransmissionType.ITEM, TransmissionType.ENERGY)
          .withSupportedUpgrades(Upgrade.SPEED, Upgrade.ENERGY, Upgrade.MUFFLING)
          .without(AttributeParticleFX.class).build();
    public static final BlockRegistryObject<BlockTile<ArmoryPrecisionProcessorTile, Machine<ArmoryPrecisionProcessorTile>>,
          ItemBlockTooltip<BlockTile<ArmoryPrecisionProcessorTile, Machine<ArmoryPrecisionProcessorTile>>>> PRECISION_PROCESSOR =
          BLOCKS.registerDetails("precision_processor", () -> new BlockTile<>(PRECISION_TYPE, properties -> properties.sound(SoundType.METAL)))
                .forItemHolder(holder -> holder.addAttachmentOnlyContainers(ContainerType.ITEM,
                      () -> ItemSlotsBuilder.builder().addInput(1).addOutput().addEnergy().build()));
    public static final BlockRegistryObject<BlockTile<ArmoryAmmunitionAssemblerTile, Machine<ArmoryAmmunitionAssemblerTile>>,
          ItemBlockTooltip<BlockTile<ArmoryAmmunitionAssemblerTile, Machine<ArmoryAmmunitionAssemblerTile>>>> AMMUNITION_ASSEMBLER =
          BLOCKS.registerDetails("ammunition_assembler", () -> new BlockTile<>(ASSEMBLER_TYPE, properties -> properties.sound(SoundType.METAL)))
                .forItemHolder(holder -> holder.addAttachmentOnlyContainers(ContainerType.ITEM,
                      () -> ItemSlotsBuilder.builder().addInput(6).addOutput(2).addEnergy().build()));
    public static final TileEntityTypeRegistryObject<ArmoryPrecisionProcessorTile> PRECISION_TILE = TILES
          .mekBuilder(PRECISION_PROCESSOR, ArmoryPrecisionProcessorTile::new)
          .clientTicker(TileEntityMekanism::tickClient).serverTicker(TileEntityMekanism::tickServer)
          .withSimple(Capabilities.CONFIG_CARD).build();
    public static final TileEntityTypeRegistryObject<ArmoryAmmunitionAssemblerTile> ASSEMBLER_TILE = TILES
          .mekBuilder(AMMUNITION_ASSEMBLER, ArmoryAmmunitionAssemblerTile::new)
          .clientTicker(TileEntityMekanism::tickClient).serverTicker(TileEntityMekanism::tickServer)
          .withSimple(Capabilities.CONFIG_CARD).build();
    public static final ContainerTypeRegistryObject<ArmoryIndustryMenu> PRECISION_MENU = MENUS.register("precision_processor",
          ArmoryIndustryTile.class, (id, inventory, tile) -> new ArmoryIndustryMenu(ArmoryIndustryRegistration.PRECISION_MENU, id, inventory, tile));
    public static final ContainerTypeRegistryObject<ArmoryIndustryMenu> ASSEMBLER_MENU = MENUS.register("ammunition_assembler",
          ArmoryIndustryTile.class, (id, inventory, tile) -> new ArmoryIndustryMenu(ArmoryIndustryRegistration.ASSEMBLER_MENU, id, inventory, tile));

    private ArmoryIndustryRegistration() {
    }

    private static ILangEntry description(String id) {
        return () -> "description.mekanismarmory." + id;
    }

    public static void register(IEventBus bus) {
        ArmoryIndustryData.DATA_COMPONENTS.register(bus);
        BLOCKS.register(bus);
        TILES.register(bus);
        MENUS.register(bus);
        ArmoryIndustryRecipes.TYPES.register(bus);
        ArmoryIndustryRecipes.SERIALIZERS.register(bus);
    }
}
