package dev.likeazusa2.mekanismarmory.common.transmitter;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineRouting;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelinePackets;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipeInlet;
import java.util.EnumMap;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import mekanism.api.functions.ConstantPredicates;
import mekanism.api.tier.ITier;
import mekanism.common.Mekanism;
import mekanism.common.MekanismLang;
import mekanism.common.block.attribute.AttributeTier;
import mekanism.common.block.transmitter.*;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.content.blocktype.BlockTypeTile;
import mekanism.common.integration.computer.ComputerCapabilityHelper;
import mekanism.common.integration.energy.EnergyCompatUtils;
import mekanism.common.registration.impl.BlockDeferredRegister;
import mekanism.common.registration.impl.BlockRegistryObject;
import mekanism.common.registration.impl.TileEntityTypeDeferredRegister;
import mekanism.common.registration.impl.TileEntityTypeDeferredRegister.BlockEntityTypeBuilder;
import mekanism.common.registration.impl.TileEntityTypeRegistryObject;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tier.*;
import mekanism.common.tile.base.CapabilityTileEntity;
import mekanism.common.tile.transmitter.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;

public final class ArmoryPipelines {
    private static final BlockDeferredRegister BLOCKS = new BlockDeferredRegister(MekanismArmory.MOD_ID);
    private static final TileEntityTypeDeferredRegister TILES = new TileEntityTypeDeferredRegister(MekanismArmory.MOD_ID);

    private ArmoryPipelines() {}

    public enum Kind {
        UNIVERSAL_CABLE(() -> MekanismBlocks.ULTIMATE_UNIVERSAL_CABLE.value()),
        MECHANICAL_PIPE(() -> MekanismBlocks.ULTIMATE_MECHANICAL_PIPE.value()),
        PRESSURIZED_TUBE(() -> MekanismBlocks.ULTIMATE_PRESSURIZED_TUBE.value()),
        LOGISTICAL_TRANSPORTER(() -> MekanismBlocks.ULTIMATE_LOGISTICAL_TRANSPORTER.value()),
        THERMODYNAMIC_CONDUCTOR(() -> MekanismBlocks.ULTIMATE_THERMODYNAMIC_CONDUCTOR.value());

        public final String id = name().toLowerCase(Locale.ROOT);
        private final Supplier<Block> ultimate;
        private final EnumMap<PipelineTier, Entry<?>> entries = new EnumMap<>(PipelineTier.class);

        Kind(Supplier<Block> ultimate) {
            this.ultimate = ultimate;
        }

        public BlockRegistryObject<?, ?> holder(PipelineTier tier) {
            return entries.get(tier).block;
        }

        public TileEntityTypeRegistryObject<?> tile(PipelineTier tier) {
            return entries.get(tier).tile;
        }

        public Block block(PipelineTier tier) {
            return holder(tier).value();
        }

        Block ultimate() {
            return ultimate.get();
        }

        public Block previous(PipelineTier tier) {
            return tier == PipelineTier.RADIANT ? ultimate() : block(PipelineTier.values()[tier.ordinal() - 1]);
        }
    }

    public static void register(IEventBus bus, ModContainer container) {
        bus.addListener(PipelineTier::migrateRates);
        container.registerConfig(ModConfig.Type.SERVER, PipelineTier.SPEC, "mekanismarmory-transmitters.toml");
        for (PipelineTier tier : PipelineTier.values()) {
            new Entry<>(Kind.UNIVERSAL_CABLE, tier, CableTier.ULTIMATE, MekanismLang.DESCRIPTION_CABLE, true,
                  TileEntityUniversalCable::new, builder -> {
                      EnergyCompatUtils.addBlockCapabilities(builder);
                      computer(builder);
                  });
            new Entry<>(Kind.MECHANICAL_PIPE, tier, PipeTier.ULTIMATE, MekanismLang.DESCRIPTION_PIPE, false,
                  TileEntityMechanicalPipe::new, builder -> {
                      builder.with(Capabilities.FLUID.block(), CapabilityTileEntity.FLUID_HANDLER_PROVIDER);
                      computer(builder);
                  });
            new Entry<>(Kind.PRESSURIZED_TUBE, tier, TubeTier.ULTIMATE, MekanismLang.DESCRIPTION_TUBE, true,
                  TileEntityPressurizedTube::new, builder -> {
                      builder.with(Capabilities.CHEMICAL.block(), CapabilityTileEntity.CHEMICAL_HANDLER_PROVIDER);
                      computer(builder);
                  });
            new Entry<>(Kind.LOGISTICAL_TRANSPORTER, tier, TransporterTier.ULTIMATE, MekanismLang.DESCRIPTION_TRANSPORTER, false,
                  TileEntityLogisticalTransporter::new, builder -> builder.clientTicker(TileEntityLogisticalTransporterBase::tickClient)
                        .with(Capabilities.ITEM.block(), CapabilityTileEntity.ITEM_HANDLER_PROVIDER));
            new Entry<>(Kind.THERMODYNAMIC_CONDUCTOR, tier, ConductorTier.ULTIMATE, MekanismLang.DESCRIPTION_CONDUCTOR, true,
                  TileEntityThermodynamicConductor::new, builder -> builder.with(Capabilities.HEAT, CapabilityTileEntity.HEAT_HANDLER_PROVIDER));
        }
        bus.addListener(PipelinePackets::register);
        BLOCKS.register(bus);
        TILES.register(bus);
    }

    private static <T extends TileEntityTransmitter & mekanism.common.integration.computer.IComputerTile> void computer(BlockEntityTypeBuilder<T> builder) {
        if (Mekanism.hooks.computerCompatEnabled()) {
            ComputerCapabilityHelper.addComputerCapabilities(builder, ConstantPredicates.ALWAYS_TRUE);
        }
    }

    public static void display(CreativeModeTab.Output output) {
        PipelineTier[] tiers = PipelineTier.values();
        for (Kind kind : Kind.values()) {
            for (PipelineTier tier : tiers) output.accept(kind.block(tier));
        }
    }

    @FunctionalInterface
    private interface TileFactory<T extends TileEntityTransmitter> {
        T create(Holder<Block> block, BlockPos pos, BlockState state);
    }

    private static final class Entry<T extends TileEntityTransmitter> {
        final BlockRegistryObject<BlockTransmitter<T>, PipelineItem<T>> block;
        private final TileEntityTypeRegistryObject<T> tile;

        Entry(Kind kind, PipelineTier tier, ITier nativeTier, MekanismLang description, boolean small, TileFactory<T> factory,
              Consumer<BlockEntityTypeBuilder<T>> configure) {
            block = BLOCKS.register(tier.id + "_" + kind.id, () -> create(nativeTier, description, small),
                  (b, properties) -> new PipelineItem<>(b, properties, kind, tier));
            var builder = TILES.<T>builder(block, (pos, state) -> factory.create(block, pos, state))
                  .serverTicker(PipelineRouting::tick)
                  .with(Capabilities.CONFIG_CARD, PipelineRouting::card)
                  .withSimple(Capabilities.ALLOY_INTERACTION)
                  .with(Capabilities.CONFIGURABLE, TileEntityTransmitter.CONFIGURABLE_PROVIDER);
            PipeInlet.register(builder,kind);
            configure.accept(builder);
            tile = builder.build();
            kind.entries.put(tier, this);
        }

        private BlockTransmitter<T> create(ITier base, MekanismLang description, boolean small) {
            var type = BlockTypeTile.BlockTileBuilder.<T>createBlock(() -> tile, description).with(new AttributeTier<>(base)).build();
            if (base instanceof ConductorTier) return new AlarmConductor<>(type);
            return small ? new BlockSmallTransmitter<>(type) : new BlockLargeTransmitter<>(type);
        }
    }

    public static Kind kind(TileEntityTransmitter tile) {
        return tile.getBlockState().getBlock().asItem() instanceof PipelineItem<?> item ? item.kind : null;
    }

    public static PipelineTier tier(TileEntityTransmitter tile) {
        return tile.getBlockState().getBlock().asItem() instanceof PipelineItem<?> item ? item.tier : null;
    }
}
