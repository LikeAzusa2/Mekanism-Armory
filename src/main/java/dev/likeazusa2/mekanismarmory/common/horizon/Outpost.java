package dev.likeazusa2.mekanismarmory.common.horizon;

import dev.likeazusa2.mekanismarmory.common.multiblock.IndustrialFieldHazard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import static dev.likeazusa2.mekanismarmory.common.horizon.HorizonBlocks.*;

/** One station per dimension. The footprint and every arrival check fit within chunk 0,0. */
public final class Outpost extends SavedData {
    private static final Factory<Outpost> FACTORY = new Factory<>(Outpost::new, Outpost::load);
    private int deck;

    private Outpost() {}
    private static Outpost load(CompoundTag tag, HolderLookup.Provider lookup) {
        Outpost data = new Outpost();
        data.deck = tag.getInt("deck");
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        tag.putInt("deck", deck);
        return tag;
    }

    public static BlockPos ensure(ServerLevel level) {
        Outpost data = level.getDataStorage().computeIfAbsent(FACTORY, "mekanismarmory_outpost_01");
        if (data.deck == 0) data.build(level);
        for (int r = 0; r <= 6; ++r) {
            for (int dx = -r; dx <= r; ++dx) for (int dz = -r; dz <= r; ++dz) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                BlockPos pos = new BlockPos(8 + dx, data.deck + 1, 9 + dz);
                if (safe(level, pos)) return pos;
            }
        }
        // A destroyed or occupied deck must not cause regeneration over a player build.
        for (int y = data.deck + 9; y < level.getMaxBuildHeight() - 2; y += 3) {
            BlockPos pos = new BlockPos(8, y, 9);
            if (safe(level, pos)) return pos;
            AABB area = new AABB(pos).inflate(1);
            if (level.getWorldBorder().isWithinBounds(pos) && level.getBlockStates(area).allMatch(BlockState::isAir)
                  && !IndustrialFieldHazard.unsafe(level, area) && level.noCollision(area)
                  && level.getEntities((Entity) null, area, e -> !e.isSpectator()).isEmpty()) {
                for (int x = 7; x <= 9; x++) for (int z = 8; z <= 10; z++) {
                    level.setBlock(new BlockPos(x, y - 1, z), DECK.get().defaultBlockState(), Block.UPDATE_CLIENTS);
                }
                return pos;
            }
        }
        throw new IllegalStateException("No free landing space above Outpost 01");
    }

    private static boolean safe(ServerLevel level, BlockPos pos) {
        BlockState floor = level.getBlockState(pos.below());
        return (floor.is(DECK.get()) || floor.is(HULL.get()) || floor.is(FRAME.get()) || floor.is(LIGHT.get()))
              && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
              && HorizonLanding.safe(level, pos, null);
    }

    private void put(ServerLevel level, int x, int y, int z, Block block) {
        level.setBlock(new BlockPos(x, deck + y, z), block.defaultBlockState(), Block.UPDATE_CLIENTS);
    }

    private void build(ServerLevel level) {
        int ground = level.getMinBuildHeight();
        for (int x = 1; x <= 14; x++) for (int z = 1; z <= 14; z++) {
            ground = Math.max(ground, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z));
        }
        deck = Math.min(level.getMaxBuildHeight() - 10, Math.max(48, ground + 2));
        // Chamfered deck with a pair of recessed approach lights and an open view to the south.
        for (int x = 1; x <= 14; x++) for (int z = 1; z <= 14; z++) {
            int edgeX = Math.min(x - 1, 14 - x), edgeZ = Math.min(z - 1, 14 - z);
            if (edgeX + edgeZ < 2) continue;
            boolean edge = edgeX == 0 || edgeZ == 0 || edgeX + edgeZ == 2;
            if (edge || x == 4 || x == 11) put(level, x, -1, z, FRAME.get());
            boolean path = (x == 7 || x == 9) && (z == 5 || z == 8 || z == 12);
            boolean pad = x >= 10 && x <= 12 && z >= 5 && z <= 7;
            put(level, x, 0, z, path ? LIGHT.get() : edge ? FRAME.get() : pad ? HULL.get() : DECK.get());
        }
        for (int x : new int[]{2, 5, 10, 13}) for (int z : new int[]{3, 8, 12}) {
            for (int y = -1; deck + y > level.getMinBuildHeight(); --y) {
                var at = new BlockPos(x, deck + y, z);
                if (y < -1 && level.getBlockState(at).isSolidRender(level, at)) break;
                put(level, x, y, z, y == -2 ? HULL.get() : FRAME.get());
            }
        }
        // A weathered, partly open observation cabin on the west of the landing pad.
        for (int x = 2; x <= 7; x++) for (int z = 3; z <= 8; z++) {
            boolean edge = x == 2 || z == 3 || z == 8 || x == 7;
            boolean post = (x == 2 || x == 7) && (z == 3 || z == 8);
            if (edge && !(x == 7 && z >= 5 && z <= 6) && !(z == 8 && x >= 5 && x <= 6)) {
                for (int y = 1; y <= 4; y++) put(level, x, y, z, post ? FRAME.get()
                      : y == 1 ? HULL.get() : y == 4 ? LIGHT.get() : GLASS.get());
            }
            put(level, x, 5, z, edge ? FRAME.get() : HULL.get());
            if (edge && z != 8) put(level, x, 6, z, SLAB.get());
        }
        for (int i = 0; i < 5; i++) {
            level.setBlock(new BlockPos(3, deck + 1 + i, 13 - i), STAIRS.get().defaultBlockState()
                  .setValue(StairBlock.FACING, Direction.NORTH), Block.UPDATE_CLIENTS);
            // Two-deep stringer, anchored to the deck at the top landing.
            for (int y = i; y >= (i == 4 ? 1 : Math.max(1, i - 1)); y--) {
                put(level, 3, y, 13 - i, FRAME.get());
            }
        }
        for (int x : new int[]{2, 13}) for (int z : new int[]{10, 12}) put(level, x, 1, z, SLAB.get());
        put(level, 5, 1, 11, TERMINAL.get());
        put(level, 11, 1, 6, BEACON.get());
        for (int x : new int[]{10, 12}) for (int z : new int[]{5, 7}) put(level, x, 1, z, PYLON.get());
        setDirty();
    }
}
