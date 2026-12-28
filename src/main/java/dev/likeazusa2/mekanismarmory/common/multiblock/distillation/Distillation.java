package dev.likeazusa2.mekanismarmory.common.multiblock.distillation;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.InteriorUpdates;
import mekanism.common.capabilities.Capabilities;
import dev.likeazusa2.mekanismarmory.common.multiblock.ProcessingCasing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import mekanism.common.registration.impl.ContainerTypeDeferredRegister;
import mekanism.common.registration.impl.ContainerTypeRegistryObject;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.*;

public final class Distillation {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MekanismArmory.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MekanismArmory.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> TILES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MekanismArmory.MOD_ID);
    private static final ContainerTypeDeferredRegister MENUS = new ContainerTypeDeferredRegister(MekanismArmory.MOD_ID);
    public static final IntegerProperty MODE = IntegerProperty.create("mode", 0, Tower.SLOTS + 1);
    public static final BooleanProperty GAS = BooleanProperty.create("gas");
    public static final DeferredBlock<Block> CASING = part("distillation_casing", props -> new Shell(props, false));
    public static final DeferredBlock<Block> CONTROLLER = part("distillation_controller", props -> new Shell(props, true));
    public static final DeferredBlock<Block> PORT = part("distillation_port", Port::new);
    public static final DeferredBlock<Block> TOP = part("distillation_condenser", Block::new);
    public static final DeferredBlock<Block> RADIANT = part("radiant_distillation_tray", Tray::new);
    public static final DeferredBlock<Block> RESONANT = part("resonant_distillation_tray", Tray::new);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Tower>> TILE = TILES.register("distillation_controller",
          () -> BlockEntityType.Builder.of(Tower::new, CONTROLLER.get(), CASING.get()).build(null));
    public static final ContainerTypeRegistryObject<TowerMenu> MENU = MENUS.register("distillation_controller",
          (int id, net.minecraft.world.entity.player.Inventory inventory) -> new TowerMenu(id, inventory, null));

    private static DeferredBlock<Block> part(String name, java.util.function.Function<BlockBehaviour.Properties, Block> factory) {
        var block = BLOCKS.registerBlock(name, factory, BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    public static void display(net.minecraft.world.item.CreativeModeTab.Output output) {
        ITEMS.getEntries().stream().filter(item -> item.get() != CONTROLLER.get().asItem()).forEach(item -> output.accept(item.get()));
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        TILES.register(bus);
        MENUS.register(bus);
        bus.addListener(Distillation::capabilities);
        bus.addListener(TowerSelection::register);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.OnDatapackSyncEvent e) -> {
            if (e.getPlayer() == null) DistillationRoutes.invalidate(e.getPlayerList().getServer().getRecipeManager());
        });
    }

    private static void capabilities(RegisterCapabilitiesEvent e) {
        e.registerBlock(Capabilities.STRICT_ENERGY.block(), (level, pos, state, be, side) ->
              state.getValue(MODE) == 0 ? outlet(level, pos, 0) : null, PORT.get());
        e.registerBlock(Capabilities.FLUID.block(), (level, pos, state, be, side) -> {
            int mode = state.getValue(MODE);
            return mode >= 1 && !state.getValue(GAS) ? outlet(level, pos, mode) : null;
        }, PORT.get());
        e.registerBlock(Capabilities.CHEMICAL.block(), (level, pos, state, be, side) ->
              state.getValue(MODE) >= 2 && state.getValue(GAS) ? outlet(level, pos, state.getValue(MODE)) : null, PORT.get());
    }

    private static TowerPort outlet(Level level, BlockPos pos, int mode) {
        if (!(level instanceof InteriorUpdates.Access index)) return null;
        Tower tower = index.armory$interiorUpdates().towerAt(pos);
        return tower == null ? null : tower.port(pos, mode);
    }

    private static final class Tray extends Block {
        private static final VoxelShape PLATE = Block.box(0, 6, 0, 16, 9, 16);
        Tray(Properties properties) { super(properties.noOcclusion()); }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return PLATE;
        }
        @Override protected boolean skipRendering(BlockState state, BlockState other, net.minecraft.core.Direction direction) {
            return direction.getAxis().isHorizontal() && other.getBlock() instanceof Tray;
        }
    }

    private static final class Shell extends ProcessingCasing {
        Shell(Properties properties, boolean legacy) { super(properties, legacy); }

        @Override protected boolean fits(ServerLevel level, BlockPos pos, Direction front) {
            if (!(level.getBlockState(pos.above()).getBlock() instanceof mekanism.generators.common.block.BlockReactorGlass)) return false;
            var inside = pos.relative(front.getOpposite()).above();
            if (!level.hasChunkAt(inside)) return false;
            var tray = level.getBlockState(inside);
            if (!tray.is(RADIANT.get()) && !tray.is(RESONANT.get())) return false;
            return TowerShape.find(level, pos, front) != null;
        }

        @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().getValue(BOUND) ? defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                  context.getHorizontalDirection().getOpposite()) : defaultBlockState();
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return state.getValue(BOUND) ? new Tower(pos, state) : null;
        }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            if (type != TILE.get()) return null;
            if (level.isClientSide) return (world, pos, block, tile) -> ((Tower) tile).tickAudio();
            return (world, pos, block, tile) -> ((Tower) tile).tick();
        }
        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (player instanceof ServerPlayer server) {
                var index = ((InteriorUpdates.Access) level).armory$interiorUpdates();
                var owner = index.towerShell(pos);
                if (owner != null) {
                    server.openMenu(new SimpleMenuProvider((id, inv, user) -> new TowerMenu(id, inv, owner).fromCasing(pos),
                          CONTROLLER.get().getName()));
                } else if (state.is(CONTROLLER.get()) && level.getBlockEntity(pos) instanceof Tower old) {
                    server.openMenu(new SimpleMenuProvider((id, inv, user) -> new TowerMenu(id, inv, old), getName()));
                } else {
                    index.recheck(pos);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }

    private static final class Port extends Block {
        Port(Properties properties) {
            super(properties);
            registerDefaultState(defaultBlockState().setValue(MODE, 0).setValue(GAS, false));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(MODE, GAS); }
        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (!level.isClientSide && player.mayBuild() && !player.isSpectator()) {
                int mode = Math.floorMod(state.getValue(MODE) + (player.isShiftKeyDown() ? -1 : 1), Tower.SLOTS + 2);
                var tower = ((InteriorUpdates.Access) level).armory$interiorUpdates().towerAt(pos);
                var product = mode < 2 || tower == null ? DistillationRoutes.Product.EMPTY : tower.products[mode - 2];
                level.setBlockAndUpdate(pos, state.setValue(MODE, mode).setValue(GAS, product.gas()));
                level.invalidateCapabilities(pos);
                player.displayClientMessage(mode < 2 ? Component.translatable("distillation.armory.port." + mode)
                      : Component.translatable("distillation.armory.outlet", mode - 1, product.empty()
                            ? Component.translatable("distillation.armory.empty") : product.name()), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
