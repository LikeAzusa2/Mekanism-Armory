package dev.likeazusa2.mekanismarmory.common.horizon;

import dev.likeazusa2.mekanismarmory.common.multiblock.IndustrialFieldHazard;
import dev.likeazusa2.mekanismarmory.common.multiblock.LunarArray;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

record HorizonLanding(ServerLevel level, BlockPos pos) {
    static CompoundTag data(ServerPlayer player) {
        CompoundTag root = player.getPersistentData();
        if (!root.contains(Player.PERSISTED_NBT_TAG)) root.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
        CompoundTag persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        if (!persisted.contains("mekanismarmory:horizon")) persisted.put("mekanismarmory:horizon", new CompoundTag());
        return persisted.getCompound("mekanismarmory:horizon");
    }

    static void saveOrigin(ServerPlayer p, BlockPos base) {
        var tag = data(p);
        tag.putString("source", p.level().dimension().location().toString());
        tag.putLong("position", p.blockPosition().asLong());
        tag.putLong("base", base.asLong());
        tag.putBoolean("pending", true);
    }

    static boolean safe(ServerLevel level, BlockPos pos, BlockPos base) {
        return safe(level, pos, base, null);
    }

    static boolean safe(ServerLevel level, BlockPos pos, BlockPos base, ServerPlayer ignore) {
        if (level.isOutsideBuildHeight(pos.above()) || level.isOutsideBuildHeight(pos.below())
              || !level.getWorldBorder().isWithinBounds(pos) || !level.hasChunkAt(pos)) return false;
        var floor = level.getBlockState(pos.below());
        if (!floor.isFaceSturdy(level, pos.below(), Direction.UP) || floor.is(Blocks.MAGMA_BLOCK)
              || floor.is(Blocks.CACTUS) || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE)) return false;
        AABB box = new AABB(pos.getX() + .17, pos.getY(), pos.getZ() + .17,
              pos.getX() + .83, pos.getY() + 1.85, pos.getZ() + .83);
        if (base != null && LunarArray.fieldBounds(base).intersects(box) && LunarArray.touchesField(base, box)) return false;
        for (int h = 0; h < 2; h++) {
            var state = level.getBlockState(pos.above(h));
            if (!state.getFluidState().isEmpty() || state.is(BlockTags.FIRE) || state.is(Blocks.POWDER_SNOW)
                  || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.NETHER_PORTAL)
                  || state.is(Blocks.END_PORTAL) || state.is(Blocks.END_GATEWAY)) return false;
        }
        return !IndustrialFieldHazard.unsafe(level, box) && level.noCollision(ignore, box) && level.getEntities(ignore, box,
              e -> e instanceof Player && !e.isSpectator()).isEmpty();
    }

    private static HorizonLanding near(ServerLevel level, BlockPos pos, BlockPos base, boolean surface) {
        if (level == null || level.dimension() == HorizonTransit.LEVEL || pos == null
              || !level.getWorldBorder().isWithinBounds(pos)) return null;
        // Only the trusted origin, bed and world spawn may load a chunk. Skip unloaded neighbours.
        level.getChunkAt(pos);
        for (BlockPos candidate : BlockPos.spiralAround(pos, 8, Direction.EAST, Direction.SOUTH)) {
            if (!level.hasChunkAt(candidate)) continue;
            if (surface) {
                BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, candidate);
                if (safe(level, top, base)) return new HorizonLanding(level, top);
            } else {
                for (int y = 0; y <= 6; y++) {
                    BlockPos test = candidate.above(y % 2 == 0 ? y / 2 : -(y + 1) / 2);
                    if (safe(level, test, base)) return new HorizonLanding(level, test.immutable());
                }
            }
        }
        return null;
    }

    static HorizonLanding home(ServerPlayer p) {
        CompoundTag tag = data(p);
        var source = ResourceLocation.tryParse(tag.getString("source"));
        if (source != null && tag.contains("position")) {
            var level = p.server.getLevel(ResourceKey.create(Registries.DIMENSION, source));
            var origin = near(level, BlockPos.of(tag.getLong("position")), BlockPos.of(tag.getLong("base")), false);
            if (origin != null) return origin;
        }
        var bed = near(p.server.getLevel(p.getRespawnDimension()), p.getRespawnPosition(), null, false);
        if (bed != null) return bed;
        ServerLevel world = p.server.overworld();
        return near(world, world.getSharedSpawnPos(), null, true);
    }

    /** Pathological case: every return target is blocked. Never teleport into a now-solid saved block. */
    static void shelter(ServerPlayer p, BlockPos near) {
        ServerLevel level = p.serverLevel();
        BlockPos center = level.getWorldBorder().isWithinBounds(near) ? near : level.getSharedSpawnPos();
        level.getChunkAt(center);
        for (BlockPos column : BlockPos.spiralAround(center, 4, Direction.EAST, Direction.SOUTH)) {
            if (!level.hasChunkAt(column) || !level.getWorldBorder().isWithinBounds(column)) continue;
            int bottom = Math.max(level.getMinBuildHeight() + 1, level.getHeight(Heightmap.Types.WORLD_SURFACE,
                  column.getX(), column.getZ()) + 1);
            if (bottom >= level.getMaxBuildHeight() - 2) continue;
            BlockPos feet = new BlockPos(column.getX(), bottom, column.getZ());
            AABB space = new AABB(feet.below()).expandTowards(0, 2, 0);
            if (!level.getBlockStates(space).allMatch(net.minecraft.world.level.block.state.BlockState::isAir)
                  || IndustrialFieldHazard.unsafe(level, space) || !level.getEntities(p, space).isEmpty()) continue;
            if (level.setBlockAndUpdate(feet.below(), HorizonBlocks.DECK.get().defaultBlockState())
                  && safe(level, feet, null, p) && new HorizonLanding(level, feet).move(p, false)) return;
        }
        // No world edits are possible in a completely enclosed border.
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
        p.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.SLOW_FALLING, 200));
    }

    boolean move(ServerPlayer player, boolean entering) {
        Vec3 feet = Vec3.atBottomCenterOf(pos);
        player.stopRiding();
        if (player.isSleeping()) player.stopSleepInBed(true, false);
        player.teleportTo(level, feet.x, feet.y, feet.z, entering ? 0 : player.getYRot(), entering ? -18 : 0);
        player.setDeltaMovement(Vec3.ZERO);
        player.resetFallDistance();
        player.hurtMarked = true;
        return player.serverLevel() == level && player.distanceToSqr(feet) < 1;
    }
}
