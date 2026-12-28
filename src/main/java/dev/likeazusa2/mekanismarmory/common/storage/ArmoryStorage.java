package dev.likeazusa2.mekanismarmory.common.storage;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunRecipes;
import java.util.EnumMap;
import java.util.Locale;
import mekanism.api.functions.ConstantPredicates;
import mekanism.common.MekanismLang;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.item.ItemSlotsBuilder;
import mekanism.common.block.attribute.*;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.content.blocktype.Machine;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.recipe.serializer.MekanismRecipeSerializer;
import mekanism.common.registration.impl.*;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismContainerTypes;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.bus.api.IEventBus;
import dev.likeazusa2.mekanismarmory.mixin.BinLimitAccessor;
import dev.likeazusa2.mekanismarmory.mixin.CubeCapacityAccessor;
import dev.likeazusa2.mekanismarmory.mixin.CubeRateAccessor;
import mekanism.common.attachments.containers.energy.EnergyContainersBuilder;
import mekanism.common.attachments.containers.item.ComponentBackedBinInventorySlot;
import mekanism.common.block.BlockEnergyCube;
import mekanism.common.block.basic.BlockBin;
import mekanism.common.item.block.ItemBlockBin;
import mekanism.common.item.block.ItemBlockEnergyCube;
import mekanism.common.tier.BinTier;
import mekanism.common.tier.EnergyCubeTier;
import mekanism.common.tile.TileEntityBin;
import mekanism.common.tile.TileEntityEnergyCube;
import mekanism.common.util.StorageUtils;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class ArmoryStorage {
    static final DeferredHolder<RecipeSerializer<?>, MekanismRecipeSerializer<StorageUpgradeRecipe>> UPGRADE =
          ArmoryGunRecipes.RECIPE_SERIALIZERS.register("storage_upgrade", () -> MekanismRecipeSerializer.wrapped(StorageUpgradeRecipe::new));
    private static final BlockDeferredRegister BLOCKS = new BlockDeferredRegister(MekanismArmory.MOD_ID);
    private static final TileEntityTypeDeferredRegister TILES = new TileEntityTypeDeferredRegister(MekanismArmory.MOD_ID);
    private static final EnumMap<Rank, ArmoryStorage> TIERS = new EnumMap<>(Rank.class);

    public final Rank rank;
    public final BlockRegistryObject<BlockEnergyCube, ItemBlockEnergyCube> cube;
    public final BlockRegistryObject<BlockBin, ItemBlockBin> bin;
    public final TileEntityTypeRegistryObject<TileEntityEnergyCube> cubeTile;
    public final TileEntityTypeRegistryObject<TileEntityBin> binTile;
    private final int factor;
    public final StorageComponents components;
    private final ArmoryStorage previous;

    public static void register(IEventBus bus) {
        ArmoryStorage previous = null;
        for (Rank rank : Rank.values()) {
            previous = new ArmoryStorage(rank, previous);
            TIERS.put(rank, previous);
        }
        BLOCKS.register(bus);
        StorageComponents.ITEMS.register(bus);
        TILES.register(bus);
    }

    public static ArmoryStorage get(Rank rank) {
        return TIERS.get(rank);
    }

    public static ArmoryStorage of(Block block) {
        return block.asItem() instanceof StorageItem item ? item.storage() : null;
    }

    public static void display(CreativeModeTab.Output output) {
        for (var storage : TIERS.values()) {
            output.accept(storage.cube);
            output.accept(StorageUtils.getFilledEnergyVariant(storage.cube.getItemHolder()));
        }
        for (var storage : TIERS.values()) output.accept(storage.bin);
        for (var storage : TIERS.values()) output.accept(storage.components.cell);
        for (var storage : TIERS.values()) output.accept(storage.components.provider);
        for (var storage : TIERS.values()) output.accept(storage.components.drive.value());
    }

    public BlockRegistryObject<?, ?> upgrade(Block block) {
        if (block == (previous == null ? MekanismBlocks.ULTIMATE_ENERGY_CUBE : previous.cube).value()) return cube;
        if (block == (previous == null ? MekanismBlocks.ULTIMATE_BIN : previous.bin).value()) return bin;
        return null;
    }

    // Keep Mek's concrete slot/container types for its bin recipes, lock handling, computer methods and menus.
    // Set limits only on the newly-created storage instance, before any saved contents are loaded.
    private ArmoryStorage(Rank rank, ArmoryStorage previous) {
        this.rank = rank;
        this.previous = previous;
        factor = previous == null ? 4 : previous.factor * 4;
        components = new StorageComponents(rank, factor, BLOCKS, TILES);
        String prefix = rank.name().toLowerCase(Locale.ROOT);
        cube = BLOCKS.register(prefix + "_energy_cube", this::cubeBlock, (block, props) -> new CubeItem(block, props));
        cube.forItemHolder(holder -> holder.addAttachmentOnlyContainers(ContainerType.ITEM,
              () -> ItemSlotsBuilder.builder().addEnergy().addDrainEnergy().build()));
        cubeTile = TILES.<TileEntityEnergyCube>mekBuilder(cube, (pos, state) -> {
            var tile = new TileEntityEnergyCube(cube, pos, state);
            var container = tile.getEnergyContainer();
            ((CubeCapacityAccessor) container).armory$capacity(energyCapacity());
            ((CubeRateAccessor) container).armory$rate(this::output);
            return tile;
        }).serverTicker(TileEntityMekanism::tickServer).withSimple(Capabilities.CONFIG_CARD).build();

        bin = BLOCKS.register(prefix + "_bin", this::binBlock, (block, props) -> new BinItem(block, props));
        bin.forItemHolder(holder -> holder.addAttachmentOnlyContainers(ContainerType.ITEM,
              () -> ItemSlotsBuilder.builder().addSlot(ComponentBackedBinInventorySlot::create).build()));
        binTile = TILES.<TileEntityBin>mekBuilder(bin, (pos, state) -> {
            var tile = new TileEntityBin(bin, pos, state);
            ((BinLimitAccessor) tile.getBinSlot()).armory$limit(binCapacity());
            return tile;
        }).serverTicker(TileEntityMekanism::tickServer).withSimple(Capabilities.CONFIGURABLE).build();
    }

    private BlockEnergyCube cubeBlock() {
        return new BlockEnergyCube(Machine.MachineBuilder.<TileEntityEnergyCube>createMachine(() -> cubeTile, MekanismLang.DESCRIPTION_ENERGY_CUBE)
              .withGui(() -> MekanismContainerTypes.ENERGY_CUBE).withEnergyConfig(this::energyCapacity)
              .with(new AttributeTier<>(EnergyCubeTier.ULTIMATE), new AttributeStateFacing(BlockStateProperties.FACING))
              .withSideConfig(TransmissionType.ENERGY, TransmissionType.ITEM)
              .without(AttributeParticleFX.class, AttributeStateActive.class, AttributeUpgradeSupport.class)
              .withComputerSupport(EnergyCubeTier.ULTIMATE, "EnergyCube").build());
    }

    private BlockBin binBlock() {
        return new BlockBin(Machine.MachineBuilder.<TileEntityBin>createMachine(() -> binTile, MekanismLang.DESCRIPTION_BIN)
              .with(new AttributeTier<>(BinTier.ULTIMATE))
              .without(AttributeParticleFX.class, Attributes.AttributeSecurity.class, AttributeUpgradeSupport.class, Attributes.AttributeRedstone.class)
              .withComputerSupport(BinTier.ULTIMATE, "Bin").build(), props -> props.mapColor(BinTier.ULTIMATE.getBaseTier().getMapColor()));
    }

    public int binCapacity() { return (int) Math.min(Integer.MAX_VALUE, (long) BinTier.ULTIMATE.getStorage() * factor); }
    public long energyCapacity() { return scale(EnergyCubeTier.ULTIMATE.getMaxEnergy()); }
    public long output() { return scale(EnergyCubeTier.ULTIMATE.getOutput()); }

    private long scale(long value) {
        return value > Long.MAX_VALUE / factor ? Long.MAX_VALUE : value * factor;
    }

    public interface StorageItem {
        ArmoryStorage storage();
    }

    private final class CubeItem extends ItemBlockEnergyCube implements StorageItem {
        CubeItem(BlockEnergyCube block, Properties props) { super(block, props); }
        @Override public ArmoryStorage storage() { return ArmoryStorage.this; }
        @Override public Component getName(ItemStack stack) { return Component.translatable(getDescriptionId(stack)).withColor(rank.color); }

        @Override
        protected EnergyContainersBuilder addDefaultEnergyContainers(EnergyContainersBuilder builder) {
            return builder.addBasic(ConstantPredicates.alwaysTrue(), ConstantPredicates.alwaysTrue(),
                  ArmoryStorage.this::output, ArmoryStorage.this::energyCapacity);
        }
    }

    private final class BinItem extends ItemBlockBin implements StorageItem {
        BinItem(BlockBin block, Properties props) { super(block, props); }
        @Override public ArmoryStorage storage() { return ArmoryStorage.this; }
        @Override public Component getName(ItemStack stack) { return Component.translatable(getDescriptionId(stack)).withColor(rank.color); }
    }
}
