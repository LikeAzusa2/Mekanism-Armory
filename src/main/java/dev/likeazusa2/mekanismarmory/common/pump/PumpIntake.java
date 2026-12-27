package dev.likeazusa2.mekanismarmory.common.pump;

import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.common.capabilities.fluid.BasicFluidTank;
import mekanism.common.config.MekanismConfig;
import mekanism.common.registries.MekanismFluids;
import mekanism.common.util.EnumUtils;
import mekanism.common.util.WorldUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup.Provider;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;

/** Keep only the boundary of the connected deposit. Never copy or shuffle the deposit on a tick. */
final class PumpIntake {
    private static final int BLOCKED = -1;
    private final BlockPos pump, below;
    private final LongLinkedOpenHashSet boundary = new LongLinkedOpenHashSet();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private FluidStack source = FluidStack.EMPTY;
    private int retry;

    PumpIntake(BlockPos pump) {
        this.pump = pump;
        below = pump.below();
    }

    int collect(ServerLevel world, BasicFluidTank tank, int budget, boolean filter) {
        if (retry > 0) {
            retry--;
            return 0;
        }
        int result = trySource(world, below, tank, budget, filter);
        if (result != 0) return Math.max(result, 0);
        int range = MekanismConfig.general.maxPumpRange.get();
        int checks = Math.min(3, boundary.size());
        for (int i = 0; i < checks; i++) {
            long key = boundary.firstLong();
            BlockPos node = BlockPos.of(key);
            boolean unloaded = false;
            for (int side = -1; side < EnumUtils.DIRECTIONS.length; side++) {
                if (side < 0) cursor.set(node);
                else cursor.setWithOffset(node, EnumUtils.DIRECTIONS[side]);
                if (cursor.equals(below) || pump.distSqr(cursor) > range * range) continue;
                if (!world.hasChunkAt(cursor)) {
                    unloaded = true;
                    continue;
                }
                result = trySource(world, cursor, tank, budget, filter);
                if (result != 0) return Math.max(result, 0);
            }
            if (unloaded) boundary.addAndMoveToLast(key);
            else boundary.removeFirstLong();
        }
        if (boundary.isEmpty()) {
            reset();
            retry = 4;
        }
        return 0;
    }

    private int trySource(ServerLevel world, BlockPos pos, BasicFluidTank tank, int budget, boolean filter) {
        var state = WorldUtils.getBlockStateIfLoaded(world, pos);
        if (state == null || !(state.getBlock() instanceof BucketPickup pickup)) return 0;
        var fluid = state.getFluidState();
        if (fluid.isEmpty() || !fluid.isSource()) return 0;
        Fluid type = fluid.getType();
        if (!source.isEmpty() && !source.is(type)) return 0;

        boolean water = type == Fluids.WATER;
        boolean keep = !MekanismConfig.general.pumpInfiniteFluidSources.get()
              && (water && world.getGameRules().getBoolean(GameRules.RULE_WATER_SOURCE_CONVERSION)
              || type == Fluids.LAVA && world.getGameRules().getBoolean(GameRules.RULE_LAVA_SOURCE_CONVERSION));
        FluidStack stack = output(type, filter);
        if (!fits(tank, stack)) return BLOCKED;
        int count = 1;
        if (!keep) {
            var item = pickup.pickupBlock(null, world, pos.immutable(), state);
            if (item.isEmpty()) return 0;
            if (item.getItem() instanceof BucketItem bucket && bucket.content != type) {
                stack = output(bucket.content, filter);
                if (!fits(tank, stack)) return BLOCKED;
            }
        } else if (water) {
            count = Math.min(budget, tank.getNeeded() / stack.getAmount());
            stack.setAmount(stack.getAmount() * count);
        }
        tank.insert(stack, Action.EXECUTE, AutomationType.INTERNAL);
        if (source.isEmpty()) source = new FluidStack(type, 1);
        boundary.add(pos.asLong());
        world.gameEvent(null, GameEvent.FLUID_PICKUP, pos.immutable());
        return count;
    }

    private static FluidStack output(Fluid type, boolean filter) {
        return filter && type == Fluids.WATER ? MekanismFluids.HEAVY_WATER.asStack(MekanismConfig.general.pumpHeavyWaterAmount.get())
              : new FluidStack(type, 1_000);
    }

    private static boolean fits(BasicFluidTank tank, FluidStack stack) {
        return !stack.isEmpty() && stack.getAmount() <= tank.getNeeded() && (tank.isEmpty() || tank.isFluidEqual(stack));
    }

    void reset() {
        source = FluidStack.EMPTY;
        boundary.clear();
        retry = 0;
    }

    void save(CompoundTag tag, Provider provider) {
        if (source.isEmpty()) return;
        CompoundTag data = new CompoundTag();
        data.put("Source", source.save(provider));
        data.putLongArray("Boundary", boundary.toLongArray());
        tag.put("Intake", data);
    }

    void load(CompoundTag tag, Provider provider) {
        reset();
        CompoundTag data = tag.getCompound("Intake");
        source = FluidStack.parseOptional(provider, data.getCompound("Source"));
        if (!source.isEmpty()) for (long pos : data.getLongArray("Boundary")) boundary.add(pos);
    }
}
