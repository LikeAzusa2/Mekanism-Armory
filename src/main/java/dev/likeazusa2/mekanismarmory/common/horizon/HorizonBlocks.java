package dev.likeazusa2.mekanismarmory.common.horizon;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class HorizonBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MekanismArmory.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MekanismArmory.MOD_ID);
    private static BlockBehaviour.Properties rock() { return BlockBehaviour.Properties.ofFullCopy(Blocks.STONE); }
    private static BlockBehaviour.Properties metal() { return BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK).strength(3, 9); }

    public static final DeferredBlock<Block> STARROCK = part("starrock", () -> new Block(rock().strength(1.8F, 6)));
    public static final DeferredBlock<Block> DEEP = part("deep_starrock", () -> new Block(rock().strength(3.5F, 12).sound(SoundType.DEEPSLATE)));
    public static final DeferredBlock<Block> FRACTURED = part("fractured_starrock", () -> new Block(rock().lightLevel(s -> 4)));
    public static final DeferredBlock<Block> REGOLITH = part("starrock_regolith", () -> new Block(BlockBehaviour.Properties.ofFullCopy(Blocks.DIRT).sound(SoundType.SAND)));
    public static final DeferredBlock<Block> SUBSTRATE = part("event_horizon_substrate", () -> new Block(BlockBehaviour.Properties.ofFullCopy(Blocks.BEDROCK).noLootTable()));

    public static final DeferredBlock<Block> HULL = part("outpost_hull", () -> new Block(metal()));
    public static final DeferredBlock<Block> FRAME = part("outpost_frame", () -> new Block(metal()));
    public static final DeferredBlock<Block> DECK = part("outpost_deck", () -> new Block(metal()));
    public static final DeferredBlock<Block> GLASS = part("outpost_glass", () -> new TransparentBlock(
          BlockBehaviour.Properties.ofFullCopy(Blocks.GLASS).strength(1.5F, 10)));
    public static final DeferredBlock<Block> LIGHT = part("outpost_light_strip", () -> new Block(metal().lightLevel(s -> 11)));
    public static final DeferredBlock<Block> STAIRS = part("outpost_stairs", () -> new StairBlock(DECK.get().defaultBlockState(), metal()));
    public static final DeferredBlock<Block> SLAB = part("outpost_slab", () -> new SlabBlock(metal()));

    public static final DeferredBlock<Block> TERMINAL = part("observation_terminal", () -> new Panel(true));
    public static final DeferredBlock<Block> BEACON = part("emergency_return_beacon", () -> new Panel(false));
    public static final DeferredBlock<Block> PYLON = part("return_beacon_pylon", () -> new Block(metal().noOcclusion().lightLevel(s -> 8)) {
        private static final VoxelShape SHAPE = Block.box(3, 0, 3, 13, 16, 13);
        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return SHAPE;
        }
    });

    private static final Supplier<Item> FRAGMENT = ITEMS.register("star_ring_fragment", () -> new Item(new Item.Properties().stacksTo(1)));
    public static ItemStack fragment() { return new ItemStack(FRAGMENT.get()); }
    public static boolean isTerminal(BlockState state) { return state.is(TERMINAL.get()); }
    public static boolean isBeacon(BlockState state) { return state.is(BEACON.get()); }

    private static DeferredBlock<Block> part(String id, Supplier<Block> supplier) {
        DeferredBlock<Block> block = BLOCKS.register(id, supplier);
        ITEMS.register(id, () -> new BlockItem(block.get(), new Item.Properties()));
        return block;
    }

    public static void display(CreativeModeTab.Output output) {
        ITEMS.getEntries().forEach(item -> output.accept(item.get()));
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
    }

    private static final class Panel extends Block {
        private final boolean terminal;
        private static final VoxelShape DESK = Block.box(1, 0, 1, 15, 15, 15);
        private static final VoxelShape PAD = Block.box(0, 0, 0, 16, 5, 16);

        private Panel(boolean terminal) {
            super(metal().noOcclusion().lightLevel(s -> terminal ? 6 : 10));
            this.terminal = terminal;
        }

        @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return terminal ? DESK : PAD;
        }

        @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (player instanceof ServerPlayer serverPlayer && !player.isSpectator()) {
                if (terminal) HorizonTransit.terminal(serverPlayer, pos);
                else HorizonTransit.beacon(serverPlayer, pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }

    private HorizonBlocks() {}
}
