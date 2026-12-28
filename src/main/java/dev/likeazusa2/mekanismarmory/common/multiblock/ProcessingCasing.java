package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Electrolysis;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.PhaseRotary;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import mekanism.generators.common.block.BlockReactorGlass;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** Only one ordinary shell block owns a processing inventory. Keep the original
 * block entity IDs so existing machines can continue using their saved owner. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public abstract class ProcessingCasing extends Block implements EntityBlock {
    public static final BooleanProperty BOUND = BooleanProperty.create("bound");

    protected ProcessingCasing(Properties properties, boolean legacy) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(BOUND, legacy)
              .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BOUND, BlockStateProperties.HORIZONTAL_FACING);
    }

    public static boolean available(BlockState state, Block casing) {
        return state.is(casing) && !state.getValue(BOUND);
    }

    @Override protected void onRemove(BlockState state, net.minecraft.world.level.Level level, BlockPos pos,
          BlockState next, boolean moving) {
        if (!level.isClientSide && !next.is(this)) ProcessingCache.removed(level, pos);
        super.onRemove(state, level, pos, next, moving);
    }

    protected abstract boolean fits(ServerLevel level, BlockPos pos, Direction front);

    private void tryForm(ServerLevel level, BlockPos pos, BlockState state) {
        for (Direction front : Direction.Plane.HORIZONTAL) {
            if (fits(level, pos, front)) {
                level.setBlockAndUpdate(pos, state.setValue(BOUND, true).setValue(BlockStateProperties.HORIZONTAL_FACING, front));
                return;
            }
        }
    }

    @SubscribeEvent public static void tick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel server) {
            ((InteriorUpdates.Access) server).armory$interiorUpdates().assembly.flush(server);
        }
    }

    static final class Assembly {
        private static final Direction[] SIDES = Direction.values();
        private final Set<BlockPos> pending = new LinkedHashSet<>();
        private final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        private final it.unimi.dsi.fastutil.longs.LongOpenHashSet seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

        void request(BlockPos pos) { pending.add(pos.immutable()); }

        void changed(BlockPos pos, BlockState state) {
            if (part(state.getBlock()) || state.getBlock() instanceof BlockReactorGlass) pending.add(pos.immutable());
        }

        // Resolve deferred registrations only when the first level has been created.
        private static final Set<Block> PARTS = Collections.newSetFromMap(new IdentityHashMap<>());
        static {
            Collections.addAll(PARTS, Distillation.TOP.get(), Distillation.PORT.get(),
                  Distillation.RADIANT.get(), Distillation.RESONANT.get(), PhaseRotary.PORT.get(),
                  PhaseRotary.GLASS.get(), PhaseRotary.RADIANT.get(), PhaseRotary.RESONANT.get(),
                  Electrolysis.PORT.get(), Electrolysis.GLASS.get(), Electrolysis.RADIANT.get(), Electrolysis.RESONANT.get());
        }

        private static boolean part(Block b) {
            return b instanceof ProcessingCasing || PARTS.contains(b);
        }

        // Coalesce bulk placement. Walk only contiguous machine parts, never terrain
        // or foreign reactor glass. On an idle level the empty check is all we do.
        void flush(ServerLevel level) {
            if (queue.isEmpty()) {
                if (pending.isEmpty()) return;
                for (BlockPos start : pending) {
                    if (seen.add(start.asLong())) queue.add(start);
                }
                pending.clear();
            }
            var neighbor = new BlockPos.MutableBlockPos();
            int budget = 1024;
            while (!queue.isEmpty() && budget-- > 0) {
                var pos = queue.removeFirst();
                if (!level.hasChunkAt(pos)) continue;
                var state = level.getBlockState(pos);
                if (!(state.getBlock() instanceof BlockReactorGlass) && !part(state.getBlock())) continue;
                if (state.getBlock() instanceof ProcessingCasing shell && !state.getValue(BOUND)) {
                    shell.tryForm(level, pos, state);
                }
                for (var side : SIDES) {
                    neighbor.setWithOffset(pos, side);
                    if (seen.add(neighbor.asLong()) && level.hasChunkAt(neighbor) && part(level.getBlockState(neighbor).getBlock())) {
                        queue.add(neighbor.immutable());
                    }
                }
            }
            if (queue.isEmpty()) seen.clear();
        }
    }
}
