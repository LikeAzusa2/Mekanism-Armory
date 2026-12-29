package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Electrolysis;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.PhaseRotary;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mekanism.generators.common.registries.GeneratorsBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** One concrete recommended layout. Positions relative to the front bottom centre, not a controller. */
public final class CodexPlan {
    public enum Kind {
        CELL(5, 18), TOWER(1, 10), ROTOR(1, 8), FUSION, SYNTHESIS, CONDENSER, LUNAR, CORONA;
        public final int min, max;
        Kind(int min, int max) { this.min = min; this.max = max; }
        Kind() { this(1, 1); }
        public boolean adjustable() { return min < max; }
    }

    public record Spec(Kind kind, int size, boolean full, Direction front) {
        public Spec {
            if (size < kind.min || size > kind.max || !front.getAxis().isHorizontal()) throw new IllegalArgumentException();
        }
    }

    public record Cell(BlockPos pos, BlockState state) {
        public boolean directional() {
            return state.getBlock() instanceof ArmoryStructureBlock structure && switch (structure.part.role) {
                case ARRAY_EMITTER, COIL, INJECTOR -> true;
                default -> false;
            };
        }

        public boolean matches(BlockState actual) {
            if (!actual.is(state.getBlock())) return false;
            if (state.hasProperty(Electrolysis.AXIS)) return state.getValue(Electrolysis.AXIS) == actual.getValue(Electrolysis.AXIS);
            return !directional() || actual.getValue(BlockStateProperties.FACING) == state.getValue(BlockStateProperties.FACING);
        }
    }

    public final Spec spec;
    public final List<Cell> cells;
    public final List<BlockPos> clear;
    public final Map<Item, Integer> totals;
    public final BlockPos min, max;

    public CodexPlan(Spec spec) {
        this.spec = spec;
        Map<BlockPos, BlockState> states = new LinkedHashMap<>();
        Direction forward = spec.front.getOpposite();
        switch (spec.kind) {
            case LUNAR -> {
                var plan = LunarArray.plan(BlockPos.ZERO.relative(forward, LunarArray.RADIUS), spec.front);
                for (var offset : LunarArray.clearance()) states.put(plan.base().offset(offset), Blocks.AIR.defaultBlockState());
                for (var c : plan.cells()) states.put(c.pos(), c.state());
            }
            case CORONA -> {
                var plan = CoronaGenerator.plan(CoronaGenerator.base(BlockPos.ZERO.above(), spec.front), spec.front);
                for (var p : plan.clearance()) states.put(p, Blocks.AIR.defaultBlockState());
                for (var c : plan.cells()) states.put(c.pos(), c.state());
            }
            case CELL, TOWER, ROTOR -> processing(states);
            default -> ArmoryStructureBuilder.preview(MegastructureKind.valueOf(spec.kind.name()), forward, spec.full, states::put);
        }
        var built = new ArrayList<Cell>();
        var empty = new ArrayList<BlockPos>();
        var items = new LinkedHashMap<Item, Integer>();
        int x0 = 0, y0 = 0, z0 = 0, x1 = 0, y1 = 0, z1 = 0;
        for (var e : states.entrySet()) {
            var p = e.getKey();
            x0 = Math.min(x0, p.getX()); y0 = Math.min(y0, p.getY()); z0 = Math.min(z0, p.getZ());
            x1 = Math.max(x1, p.getX()); y1 = Math.max(y1, p.getY()); z1 = Math.max(z1, p.getZ());
            if (e.getValue().isAir()) empty.add(p);
            else {
                built.add(new Cell(p, e.getValue()));
                items.merge(e.getValue().getBlock().asItem(), 1, Integer::sum);
            }
        }
        min = new BlockPos(x0, y0, z0);
        max = new BlockPos(x1, y1, z1);
        totals = Collections.unmodifiableMap(items);
        cells = List.copyOf(built);
        clear = List.copyOf(empty);
    }

    // Canonical examples of the variable-length shapes. The middle of the front row remains casing.
    private void processing(Map<BlockPos, BlockState> states) {
        int length = switch (spec.kind) {
            case CELL -> spec.size;
            case TOWER -> 7;
            default -> spec.size * 2 + 1;
        };
        int height = switch (spec.kind) {
            case CELL -> 5;
            case TOWER -> spec.size + 3;
            default -> 8;
        };
        int portIndex = 0;
        for (int z = 0; z < length; z++) for (int x = -3; x <= 3; x++) for (int y = 0; y < height; y++) {
            var pos = BlockPos.ZERO.relative(spec.front.getClockWise(), x).relative(spec.front.getOpposite(), z).above(y);
            int side = Math.abs(x);
            boolean end = z == 0 || z == length - 1;
            Block block;
            if (spec.kind == Kind.CELL) {
                if (y == 0 || y == 4 || end && side == 3) block = Electrolysis.CASING.get();
                else if (end) block = z == 0 && y == 2 && side > 0 ? Electrolysis.PORT.get() : Electrolysis.CASING.get();
                else if (side == 3) block = Electrolysis.GLASS.get();
                else if (side == 1) {
                    states.put(pos, (spec.full ? Electrolysis.RESONANT : Electrolysis.RADIANT).get()
                          .defaultBlockState().setValue(Electrolysis.AXIS, spec.front.getAxis()));
                    continue;
                } else block = Blocks.AIR;
            } else if (spec.kind == Kind.TOWER) {
                boolean centre = x == 0 && z == 3;
                if (y == 0) {
                    // Eleven distinct floor ports can drive the two inputs and all nine outputs.
                    boolean port = end && side != 3 && (z != 0 || x != 0) || side == 3 && z == 3;
                    block = port ? Distillation.PORT.get() : Distillation.CASING.get();
                } else if (y == height - 1) {
                    if (end || side == 3) continue;
                    block = Distillation.TOP.get();
                } else if (centre) block = Blocks.AIR;
                else if (y == height - 2 || end && side == 3) block = Distillation.CASING.get();
                else if (end || side == 3) block = GeneratorsBlocks.REACTOR_GLASS.get();
                else block = (spec.full ? Distillation.RESONANT : Distillation.RADIANT).get();
            } else {
                if (y == 0) block = z == 0 && (side == 1 || x == 2) ? PhaseRotary.PORT.get() : PhaseRotary.CASING.get();
                else {
                    int radius = side + Math.abs(y - 4);
                    if (z == 0 || radius > 4) continue;
                    if (end || radius < 3) block = Blocks.AIR;
                    else if (z % 2 == 0) block = PhaseRotary.GLASS.get();
                    else block = (spec.full ? PhaseRotary.RESONANT : PhaseRotary.RADIANT).get();
                }
            }
            var state = block.defaultBlockState();
            // Assign the front inputs first, then provide one port for each output.
            if (block == Electrolysis.PORT.get()) state = state.setValue(Electrolysis.MODE, portIndex++);
            else if (block == Distillation.PORT.get()) state = state.setValue(Distillation.MODE, portIndex++);
            else if (block == PhaseRotary.PORT.get()) state = state.setValue(PhaseRotary.MODE, portIndex++);
            states.put(pos, state);
        }
    }

    public int height() { return max.getY() - min.getY() + 1; }
}
