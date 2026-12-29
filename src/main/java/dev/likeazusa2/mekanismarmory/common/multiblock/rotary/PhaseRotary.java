package dev.likeazusa2.mekanismarmory.common.multiblock.rotary;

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
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.*;

public final class PhaseRotary {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MekanismArmory.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MekanismArmory.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> TILES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MekanismArmory.MOD_ID);
    private static final ContainerTypeDeferredRegister MENUS = new ContainerTypeDeferredRegister(MekanismArmory.MOD_ID);
    public static final IntegerProperty MODE = IntegerProperty.create("mode", 0, 2);
    public static final DeferredBlock<Block> CASING = part("phase_rotary_casing", props -> new Shell(props, false));
    public static final DeferredBlock<Block> CONTROLLER = part("phase_rotary_controller", props -> new Shell(props, true));
    public static final DeferredBlock<Block> PORT = part("phase_rotary_port", Port::new);
    public static final DeferredBlock<Block> GLASS = part("phase_rotary_glass", Window::new);
    public static final DeferredBlock<Block> RADIANT = part("radiant_rotary_coil", Block::new);
    public static final DeferredBlock<Block> RESONANT = part("resonant_rotary_coil", Block::new);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Rotor>> TILE = TILES.register("phase_rotary_controller",
          () -> BlockEntityType.Builder.of(Rotor::new, CONTROLLER.get(), CASING.get()).build(null));
    public static final ContainerTypeRegistryObject<RotorMenu> MENU = MENUS.register("phase_rotary_controller",
          (int id, net.minecraft.world.entity.player.Inventory inventory) -> new RotorMenu(id, inventory, null));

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
        bus.addListener(PhaseRotary::capabilities);
        bus.addListener(RotorSelection::register);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.OnDatapackSyncEvent e) -> {
            if (e.getPlayer() == null) RotorRecipes.invalidate(e.getPlayerList().getServer().getRecipeManager());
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

    private static RotorPort outlet(Level level, BlockPos pos, int mode) {
        if (!(level instanceof InteriorUpdates.Access index)) return null;
        Rotor rotor = index.armory$interiorUpdates().rotorAt(pos);
        return rotor == null ? null : rotor.port(pos, mode);
    }

    private static final class Window extends Block {
        Window(Properties properties) { super(properties.noOcclusion().isViewBlocking((s,w,p) -> false)); }
        @Override protected boolean skipRendering(BlockState state, BlockState other, net.minecraft.core.Direction side) {
            return other.is(this);
        }
    }

    private static final class Shell extends ProcessingCasing {
        Shell(Properties properties, boolean legacy) { super(properties, legacy); }

        @Override protected boolean fits(ServerLevel level, BlockPos pos, Direction front) {
            var first = pos.relative(front.getOpposite()).above();
            if (!level.hasChunkAt(first)) return false;
            var coil = level.getBlockState(first);
            if (!coil.is(RADIANT.get()) && !coil.is(RESONANT.get()) || !isClear(level.getBlockState(pos.above()))) return false;
            return RotorShape.find(level, pos, front) != null;
        }

        @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().getValue(BOUND) ? defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,
                  context.getHorizontalDirection().getOpposite()) : defaultBlockState();
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return state.getValue(BOUND) ? new Rotor(pos, state) : null;
        }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            if (type != TILE.get()) return null;
            if (level.isClientSide) return (world, pos, block, tile) -> ((Rotor) tile).tickAudio();
            return (world, pos, block, tile) -> ((Rotor) tile).tick();
        }
        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (player instanceof ServerPlayer server) {
                var index = ((InteriorUpdates.Access) level).armory$interiorUpdates();
                var owner = index.rotorShell(pos);
                if (owner != null) {
                    server.openMenu(new SimpleMenuProvider((id, inv, user) -> new RotorMenu(id, inv, owner).fromCasing(pos),
                          CONTROLLER.get().getName()));
                } else if (state.is(CONTROLLER.get()) && level.getBlockEntity(pos) instanceof Rotor old) {
                    server.openMenu(new SimpleMenuProvider((id, inv, user) -> new RotorMenu(id, inv, old), getName()));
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
                int mode = Math.floorMod(state.getValue(MODE) + (player.isShiftKeyDown() ? -1 : 1), 3);
                level.setBlockAndUpdate(pos, state.setValue(MODE, mode));
                level.invalidateCapabilities(pos);
                player.displayClientMessage(Component.translatable("rotary.armory.port." + mode), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
