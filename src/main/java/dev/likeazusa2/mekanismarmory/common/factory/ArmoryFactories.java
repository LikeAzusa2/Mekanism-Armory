package dev.likeazusa2.mekanismarmory.common.factory;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunRecipes;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import mekanism.api.math.MathUtils;
import mekanism.common.block.attribute.AttributeEnergy;
import mekanism.common.block.attribute.AttributeGui;
import mekanism.common.block.prefab.BlockFactoryMachine.BlockFactory;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.content.blocktype.Factory;
import mekanism.common.content.blocktype.FactoryType;
import mekanism.common.item.block.machine.ItemBlockFactory;
import mekanism.common.registration.impl.BlockDeferredRegister;
import mekanism.common.registration.impl.BlockRegistryObject;
import mekanism.common.registration.impl.ContainerTypeDeferredRegister;
import mekanism.common.registration.impl.ContainerTypeRegistryObject;
import mekanism.common.registration.impl.ItemDeferredRegister;
import mekanism.common.registration.impl.ItemRegistryObject;
import mekanism.common.registration.impl.TileEntityTypeDeferredRegister;
import mekanism.common.registration.impl.TileEntityTypeRegistryObject;
import mekanism.common.registries.MekanismBlocks;
import mekanism.common.tier.FactoryTier;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.tile.factory.TileEntityFactory;
import mekanism.common.tile.factory.TileEntityItemStackChemicalToItemStackFactory;
import mekanism.common.tile.factory.TileEntityItemStackToItemStackFactory;
import mekanism.common.tile.factory.TileEntitySawingFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;

public final class ArmoryFactories {
    private static final BlockDeferredRegister BLOCKS = new BlockDeferredRegister(MekanismArmory.MOD_ID);
    private static final ItemDeferredRegister ITEMS = new ItemDeferredRegister(MekanismArmory.MOD_ID);
    private static final TileEntityTypeDeferredRegister TILES = new TileEntityTypeDeferredRegister(MekanismArmory.MOD_ID);
    private static final ContainerTypeDeferredRegister MENUS = new ContainerTypeDeferredRegister(MekanismArmory.MOD_ID);
    public static final ContainerTypeRegistryObject<AlloyFactoryMenu> MENU = MENUS.register("alloy_factory", TileEntityConfigurableMachine.class, AlloyFactoryMenu::new);
    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<FactoryUpgradeRecipe>> UPGRADE =
          ArmoryGunRecipes.RECIPE_SERIALIZERS.register("factory_upgrade", FactoryUpgradeRecipe.Serializer::new);

    public static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<FactoryExchangeRecipe>> EXCHANGE =
          ArmoryGunRecipes.RECIPE_SERIALIZERS.register("factory_exchange", FactoryExchangeRecipe.Serializer::new);

    private ArmoryFactories() {
    }

    public enum Rank {
        RADIANT(12, 0xFFE197), RESONANT(16, 0x7FE2C3), PHASE(20, 0x8CCFFF), SINGULARITY(24, 0xD0A4FF);

        public final int lanes;
        public final int color;
        final String prefix;
        final Map<FactoryType, Entry> machines = new EnumMap<>(FactoryType.class);
        private ItemRegistryObject<FactoryInstaller> installer;

        Rank(int lanes, int color) {
            this.lanes = lanes;
            this.color = color;
            prefix = name().toLowerCase(Locale.ROOT);
        }

        public Item installerItem() {
            return installer.value();
        }

        public Block block(FactoryType type) {
            return machines.get(type).block.value();
        }

        public Block previous(FactoryType type) {
            return this == RADIANT ? MekanismBlocks.getFactory(FactoryTier.ULTIMATE, type).value()
                  : values()[ordinal() - 1].machines.get(type).block.value();
        }
    }

    public static void register(IEventBus bus) {
        for (Rank rank : Rank.values()) {
            rank.installer = ITEMS.registerItem(rank.prefix + "_tier_installer", properties -> new FactoryInstaller(rank, properties));
            for (FactoryType type : FactoryType.values()) {
                rank.machines.put(type, new Entry(rank, type));
            }
        }
        if (net.neoforged.fml.ModList.get().isLoaded("mekmm")) MoreFactories.register(BLOCKS,TILES);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        TILES.register(bus);
        MENUS.register(bus);
    }

    public static void display(CreativeModeTab.Output output) {
        Rank[] ranks = Rank.values();
        for (Rank rank : ranks) output.accept(rank.installer.value());
        for (FactoryType type : FactoryType.values()) {
            for (Rank rank : ranks) output.accept(rank.machines.get(type).block);
        }
        FactoryExtension.display(output);
    }

    public static final class AlloyBlock extends BlockFactory<TileEntityFactory<?>> {
        public final Rank rank;
        final FactoryType process;

        AlloyBlock(Factory<TileEntityFactory<?>> factory, Rank rank, FactoryType process) {
            super(factory);
            this.rank = rank;
            this.process = process;
        }

        @Override public void setPlacedBy(net.minecraft.world.level.Level level,net.minecraft.core.BlockPos pos,
              net.minecraft.world.level.block.state.BlockState state,net.minecraft.world.entity.LivingEntity placer,
              net.minecraft.world.item.ItemStack stack) {
            super.setPlacedBy(level,pos,state,placer,stack);
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof TileEntityFactory<?> factory) {
                var radio=FactoryControl.get(factory).radio;
                if (!radio.canEdit(placer==null?null:placer.getUUID())) {
                    radio.read(new net.minecraft.nbt.CompoundTag());
                    factory.setChanged();
                }
            }
        }
    }

    static final class Entry {
        final BlockRegistryObject<AlloyBlock, ItemBlockFactory> block;
        private final TileEntityTypeRegistryObject<TileEntityFactory<?>> tile;

        Entry(Rank rank, FactoryType type) {
            String name = rank.prefix + "_" + type.getRegistryNameComponent() + "_factory";
            block = BLOCKS.register(name, () -> createBlock(rank, type), AlloyFactoryItem::new);
            block.forItemHolder(holder -> FactoryContents.configure(holder, type, rank));
            tile = TILES.<TileEntityFactory<?>>mekBuilder(block, (pos, state) -> createTile(type, pos, state))
                  .clientTicker(TileEntityMekanism::tickClient).serverTicker(TileEntityMekanism::tickServer)
                  .withSimple(Capabilities.CONFIG_CARD).build();
        }

        private AlloyBlock createBlock(Rank rank, FactoryType type) {
            // Keep the native machine attributes and shape. Never extend or mutate Mekanism's tier enum.
            Factory<TileEntityFactory<?>> factory = Factory.FactoryBuilder.<TileEntityFactory<?>>createFactory(
                  () -> tile, type, FactoryTier.ULTIMATE).build();
            AttributeEnergy energy = type.getBaseMachine().get(AttributeEnergy.class);
            factory.add(new AttributeGui(() -> MENU, null), new AttributeEnergy(energy::getUsage, () ->
                  MathUtils.clampToLong(Math.max(energy.getConfigStorage() * 0.5, energy.getUsage()) * rank.lanes * FactoryStacking.scale(rank))));
            FactoryStacking.configure(factory);
            return new AlloyBlock(factory, rank, type);
        }

        private TileEntityFactory<?> createTile(FactoryType type, BlockPos pos, BlockState state) {
            return switch (type) {
                case COMBINING -> new AlloyCombiningFactory(block, pos, state);
                case SAWING -> new AlloySawingFactory(block, pos, state);
                case COMPRESSING, INJECTING, PURIFYING, INFUSING -> new AlloyChemicalFactory(block, pos, state);
                case SMELTING, CRUSHING, ENRICHING -> new TileEntityItemStackToItemStackFactory(block, pos, state);
            };
        }
    }
}
