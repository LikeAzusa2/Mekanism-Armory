package dev.likeazusa2.mekanismarmory.common.tank;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunRecipes;
import java.util.EnumMap;
import java.util.Locale;
import mekanism.api.functions.ConstantPredicates;
import mekanism.common.MekanismLang;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.attachments.containers.chemical.ChemicalTanksBuilder;
import mekanism.common.attachments.containers.chemical.ComponentBackedChemicalTank;
import mekanism.common.attachments.containers.fluid.ComponentBackedFluidTank;
import mekanism.common.attachments.containers.fluid.FluidTanksBuilder;
import mekanism.common.attachments.containers.item.ItemSlotsBuilder;
import mekanism.common.block.attribute.*;
import mekanism.common.block.basic.BlockFluidTank;
import mekanism.common.block.prefab.BlockTile.BlockTileModel;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.content.blocktype.BlockShapes;
import mekanism.common.content.blocktype.Machine;
import mekanism.common.item.block.ItemBlockChemicalTank;
import mekanism.common.item.block.machine.ItemBlockFluidTank;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.recipe.serializer.MekanismRecipeSerializer;
import mekanism.common.registration.impl.*;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.registries.MekanismContainerTypes;
import mekanism.common.tier.ChemicalTankTier;
import mekanism.common.tier.FluidTankTier;
import mekanism.common.tile.TileEntityChemicalTank;
import mekanism.common.tile.TileEntityFluidTank;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.bus.api.IEventBus;

public final class ArmoryTanks {
    static final DeferredHolder<RecipeSerializer<?>, MekanismRecipeSerializer<TankUpgradeRecipe>> UPGRADE =
          ArmoryGunRecipes.RECIPE_SERIALIZERS.register("tank_upgrade", () -> MekanismRecipeSerializer.wrapped(TankUpgradeRecipe::new));
    private static final BlockDeferredRegister BLOCKS = new BlockDeferredRegister(MekanismArmory.MOD_ID);
    private static final TileEntityTypeDeferredRegister TILES = new TileEntityTypeDeferredRegister(MekanismArmory.MOD_ID);
    private static final EnumMap<Rank, ArmoryTanks> TIERS = new EnumMap<>(Rank.class);

    public final Rank rank;
    public final BlockRegistryObject<BlockFluidTank, ItemBlockFluidTank> fluid;
    public final BlockRegistryObject<BlockTileModel<TileEntityChemicalTank, Machine<TileEntityChemicalTank>>, ItemBlockChemicalTank> chemical;
    public final TileEntityTypeRegistryObject<TileEntityFluidTank> fluidTile;
    private final TileEntityTypeRegistryObject<TileEntityChemicalTank> chemicalTile;
    private final int factor;
    private final ArmoryTanks previous;

    public static void register(IEventBus bus) {
        ArmoryTanks previous = null;
        for (Rank rank : Rank.values()) {
            previous = new ArmoryTanks(rank, previous);
            TIERS.put(rank, previous);
        }
        BLOCKS.register(bus);
        TILES.register(bus);
    }

    public static ArmoryTanks get(Rank rank) {
        return TIERS.get(rank);
    }

    public static ArmoryTanks of(Block block) {
        return block.asItem() instanceof TankItem item ? item.tanks() : null;
    }

    public static void display(CreativeModeTab.Output output) {
        for (ArmoryTanks tanks : TIERS.values()) output.accept(tanks.fluid);
        for (ArmoryTanks tanks : TIERS.values()) output.accept(tanks.chemical);
    }

    public BlockRegistryObject<?, ?> upgrade(Block block) {
        if (block == (previous == null ? MekanismBlocks.ULTIMATE_FLUID_TANK : previous.fluid).value()) return fluid;
        if (block == (previous == null ? MekanismBlocks.ULTIMATE_CHEMICAL_TANK : previous.chemical).value()) return chemical;
        return null;
    }

    // Scale Mekanism's configured Ultimate values, with no creative/infinite behavior.
    private ArmoryTanks(Rank rank, ArmoryTanks previous) {
        this.rank = rank;
        this.previous = previous;
        factor = previous == null ? 4 : previous.factor * 4;
        String prefix = rank.name().toLowerCase(Locale.ROOT);
        fluid = BLOCKS.register(prefix + "_fluid_tank", this::fluidBlock, (block, props) -> new FluidItem(block, props));
        fluid.forItemHolder(holder -> holder.addAttachedContainerCapabilities(ContainerType.FLUID,
              () -> FluidTanksBuilder.builder().addTank((type, stack, index) -> new ComponentBackedFluidTank(stack, index,
                    ConstantPredicates.alwaysTrueBi(), ConstantPredicates.alwaysTrueBi(), ConstantPredicates.alwaysTrue(),
                    this::fluidRate, this::fluidCapacity)).build())
              .addAttachmentOnlyContainers(ContainerType.ITEM, () -> ItemSlotsBuilder.builder().addFluidInputSlot(0).addOutput().build()));
        fluidTile = TILES.<TileEntityFluidTank>mekBuilder(fluid, (pos, state) -> new TileEntityFluidTank(fluid, pos, state))
              .clientTicker(TileEntityMekanism::tickClient).serverTicker(TileEntityMekanism::tickServer)
              .withSimple(Capabilities.CONFIG_CARD).withSimple(Capabilities.CONFIGURABLE).build();

        chemical = BLOCKS.register(prefix + "_chemical_tank", this::chemicalBlock, (block, props) -> new ChemicalItem(block, props));
        chemical.forItemHolder(holder -> holder.addAttachedContainerCapabilities(ContainerType.CHEMICAL,
              () -> ChemicalTanksBuilder.builder().addTank((type, stack, index) -> new ComponentBackedChemicalTank(stack, index,
                    ConstantPredicates.alwaysTrueBi(), ConstantPredicates.alwaysTrueBi(), ConstantPredicates.alwaysTrue(),
                    this::chemicalRate, this::chemicalCapacity, null)).build())
              .addAttachmentOnlyContainers(ContainerType.ITEM, () -> ItemSlotsBuilder.builder().addChemicalDrainSlot(0).addChemicalFillSlot(0).build()));
        chemicalTile = TILES.<TileEntityChemicalTank>mekBuilder(chemical, (pos, state) -> new TileEntityChemicalTank(chemical, pos, state))
              .serverTicker(TileEntityMekanism::tickServer).withSimple(Capabilities.CONFIG_CARD).build();
    }

    private BlockFluidTank fluidBlock() {
        return new BlockFluidTank(Machine.MachineBuilder.<TileEntityFluidTank>createMachine(() -> fluidTile, MekanismLang.DESCRIPTION_FLUID_TANK)
              .withGui(() -> MekanismContainerTypes.FLUID_TANK).withCustomShape(BlockShapes.FLUID_TANK)
              .with(new AttributeTier<>(FluidTankTier.ULTIMATE))
              .without(AttributeParticleFX.class, AttributeStateFacing.class, Attributes.AttributeRedstone.class, AttributeUpgradeSupport.class)
              .withComputerSupport(FluidTankTier.ULTIMATE, "FluidTank").build());
    }

    private BlockTileModel<TileEntityChemicalTank, Machine<TileEntityChemicalTank>> chemicalBlock() {
        var type = Machine.MachineBuilder.<TileEntityChemicalTank>createMachine(() -> chemicalTile, MekanismLang.DESCRIPTION_CHEMICAL_TANK)
              .withGui(() -> MekanismContainerTypes.CHEMICAL_TANK).withCustomShape(BlockShapes.CHEMICAL_TANK)
              .with(new AttributeTier<>(ChemicalTankTier.ULTIMATE)).withSideConfig(TransmissionType.CHEMICAL, TransmissionType.ITEM)
              .without(AttributeParticleFX.class, AttributeStateActive.class, AttributeUpgradeSupport.class)
              .withComputerSupport(ChemicalTankTier.ULTIMATE, "ChemicalTank").build();
        return new BlockTileModel<>(type, properties -> properties.mapColor(ChemicalTankTier.ULTIMATE.getBaseTier().getMapColor()));
    }

    public int fluidCapacity() { return (int) Math.min(Integer.MAX_VALUE, (long) FluidTankTier.ULTIMATE.getStorage() * factor); }
    public int fluidRate() { return (int) Math.min(Integer.MAX_VALUE, (long) FluidTankTier.ULTIMATE.getOutput() * factor); }
    public long chemicalCapacity() { return scale(ChemicalTankTier.ULTIMATE.getStorage()); }
    public long chemicalRate() { return scale(ChemicalTankTier.ULTIMATE.getOutput()); }

    private long scale(long value) {
        return value > Long.MAX_VALUE / factor ? Long.MAX_VALUE : value * factor;
    }

    public interface TankItem {
        ArmoryTanks tanks();
    }

    private final class FluidItem extends ItemBlockFluidTank implements TankItem {
        FluidItem(BlockFluidTank block, Properties props) { super(block, props); }
        @Override public ArmoryTanks tanks() { return ArmoryTanks.this; }
        @Override public Component getName(ItemStack stack) { return Component.translatable(getDescriptionId(stack)).withColor(rank.color); }
    }

    private final class ChemicalItem extends ItemBlockChemicalTank implements TankItem {
        ChemicalItem(BlockTileModel<TileEntityChemicalTank, Machine<TileEntityChemicalTank>> block, Properties props) { super(block, props); }
        @Override public ArmoryTanks tanks() { return ArmoryTanks.this; }
        @Override public Component getName(ItemStack stack) { return Component.translatable(getDescriptionId(stack)).withColor(rank.color); }
    }
}
