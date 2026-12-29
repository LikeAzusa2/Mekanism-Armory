package dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis;

import static dev.likeazusa2.mekanismarmory.common.multiblock.StructureClearance.isClear;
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

public final class Electrolysis {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MekanismArmory.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MekanismArmory.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> TILES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MekanismArmory.MOD_ID);
    private static final ContainerTypeDeferredRegister MENUS = new ContainerTypeDeferredRegister(MekanismArmory.MOD_ID);
    public static final IntegerProperty MODE = IntegerProperty.create("mode", 0, 3);
    public static final EnumProperty<net.minecraft.core.Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    public static final DeferredBlock<Block> CASING = part("electrolytic_casing", props -> new Shell(props, false));
    public static final DeferredBlock<Block> CONTROLLER = part("electrolytic_controller", props -> new Shell(props, true));
    public static final DeferredBlock<Block> PORT = part("electrolytic_port", Port::new);
    public static final DeferredBlock<Block> GLASS = part("electrolytic_glass", Window::new);
    public static final DeferredBlock<Block> RADIANT = part("radiant_electrode", Electrode::new);
    public static final DeferredBlock<Block> RESONANT = part("resonant_electrode", Electrode::new);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Cell>> TILE = TILES.register("electrolytic_controller",
          () -> BlockEntityType.Builder.of(Cell::new, CONTROLLER.get(), CASING.get()).build(null));
    public static final ContainerTypeRegistryObject<CellMenu> MENU = MENUS.register("electrolytic_controller",
          (int id, net.minecraft.world.entity.player.Inventory inventory) -> new CellMenu(id, inventory, null));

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
        bus.addListener(Electrolysis::capabilities);
        bus.addListener(CellSelection::register);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.OnDatapackSyncEvent e) -> {
            if (e.getPlayer() == null) CellRecipes.invalidate(e.getPlayerList().getServer().getRecipeManager());
        });
    }

    private static void capabilities(RegisterCapabilitiesEvent e) {
        e.registerBlock(Capabilities.STRICT_ENERGY.block(), (level, pos, state, be, side) ->
              state.getValue(MODE) == 0 ? outlet(level, pos, 0) : null, PORT.get());
        e.registerBlock(Capabilities.FLUID.block(), (level, pos, state, be, side) -> {
            int mode = state.getValue(MODE);
            return mode == 1 ? outlet(level, pos, mode) : null;
        }, PORT.get());
        e.registerBlock(Capabilities.CHEMICAL.block(), (level, pos, state, be, side) ->
              state.getValue(MODE) >= 2 ? outlet(level, pos, state.getValue(MODE)) : null, PORT.get());
    }

    private static CellPort outlet(Level level, BlockPos pos, int mode) {
        if (!(level instanceof InteriorUpdates.Access index)) return null;
        Cell cell = index.armory$interiorUpdates().cellAt(pos);
        return cell == null ? null : cell.port(pos, mode);
    }

    private static final class Window extends Block {
        Window(Properties properties) { super(properties.noOcclusion().isViewBlocking((s,w,p) -> false)); }
        @Override protected boolean skipRendering(BlockState state, BlockState other, net.minecraft.core.Direction side) {
            return other.is(this);
        }
    }

    private static final class Electrode extends Block {
        private static final VoxelShape Z = Block.box(0,0,5,16,16,11), X = Block.box(5,0,0,11,16,16);
        Electrode(Properties properties) {
            super(properties.noOcclusion());
            registerDefaultState(defaultBlockState().setValue(AXIS, net.minecraft.core.Direction.Axis.Z));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(AXIS); }
        @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(AXIS, context.getHorizontalDirection().getAxis());
        }
        @Override protected VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
            return state.getValue(AXIS) == net.minecraft.core.Direction.Axis.Z ? Z : X;
        }
        @Override protected boolean skipRendering(BlockState state, BlockState other, net.minecraft.core.Direction side) {
            return side.getAxis().isVertical() && other.getBlock() instanceof Electrode && state.getValue(AXIS) == other.getValue(AXIS);
        }
    }

    private static final class Shell extends ProcessingCasing {
        Shell(Properties properties, boolean legacy) { super(properties, legacy); }

        @Override protected boolean fits(ServerLevel level, BlockPos pos, Direction front) {
            var inside = pos.relative(front.getOpposite());
            if (!level.hasChunkAt(inside) || !isClear(level.getBlockState(inside))) return false;
            var first = inside.relative(front.getClockWise());
            if (!level.hasChunkAt(first)) return false;
            var electrode = level.getBlockState(first);
            if (!electrode.is(RADIANT.get()) && !electrode.is(RESONANT.get())) return false;
            return CellShape.find(level, pos, front) != null;
        }

        @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().getValue(BOUND) ? defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                  context.getHorizontalDirection().getOpposite()) : defaultBlockState();
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return state.getValue(BOUND) ? new Cell(pos, state) : null;
        }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            if (type != TILE.get()) return null;
            if (level.isClientSide) return (world, pos, block, tile) -> ((Cell) tile).tickAudio();
            return (world, pos, block, tile) -> ((Cell) tile).tick();
        }
        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (player instanceof ServerPlayer server) {
                var index = ((InteriorUpdates.Access) level).armory$interiorUpdates();
                var owner = index.cellShell(pos);
                if (owner != null) {
                    server.openMenu(new SimpleMenuProvider((id, inv, user) -> new CellMenu(id, inv, owner).fromCasing(pos),
                          CONTROLLER.get().getName()));
                } else if (state.is(CONTROLLER.get()) && level.getBlockEntity(pos) instanceof Cell old) {
                    server.openMenu(new SimpleMenuProvider((id, inv, user) -> new CellMenu(id, inv, old), getName()));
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
            registerDefaultState(defaultBlockState().setValue(MODE, 0));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(MODE); }
        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (!level.isClientSide && player.mayBuild() && !player.isSpectator()) {
                int mode = Math.floorMod(state.getValue(MODE) + (player.isShiftKeyDown() ? -1 : 1), 4);
                level.setBlockAndUpdate(pos, state.setValue(MODE, mode));
                level.invalidateCapabilities(pos);
                player.displayClientMessage(Component.translatable("electrolysis.armory.port." + mode), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
