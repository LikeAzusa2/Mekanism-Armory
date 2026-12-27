package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;

/** Read-only local survey. The native multiblock validator remains responsible for formation. */
public record StructureGuide(MegastructureKind kind, BlockPos center, boolean rotated, Direction front, @Nullable LunarArray.Plan array,
                             @Nullable CoronaGenerator.Plan corona) {
    public StructureGuide(MegastructureKind kind, BlockPos center, boolean rotated, Direction front) {
        this(kind, center, rotated, front, null);
    }
    public StructureGuide(MegastructureKind kind, BlockPos center, boolean rotated, Direction front, @Nullable LunarArray.Plan array) {
        this(kind, center, rotated, front, array, kind == MegastructureKind.CORONA
              ? CoronaGenerator.plan(center.below(CoronaGenerator.CENTER_Y), front) : null);
    }
    public int height() { return array == null ? kind.sizeY : LunarArray.HEIGHT; }
    public static StructureGuide locate(Level level, ArmoryMegastructures.Part anchor, BlockPos pos, Direction front, boolean lunar) {
        if (!lunar || anchor.family.kind != MegastructureKind.CONDENSER) return locate(level, anchor, pos, front);
        var base = anchor.role == StructurePart.CORE ? pos.below(4) : pos.relative(front.getOpposite(), 9);
        return new StructureGuide(anchor.family.kind, base.above(8), false, front, LunarArray.plan(base, front));
    }
    public int width() { return array != null ? 25 : rotated ? kind.sizeZ : kind.sizeX; }
    public int depth() { return array != null ? 25 : rotated ? kind.sizeX : kind.sizeZ; }
    public BlockPos min() {
        if (corona != null) return corona.min();
        return array != null ? array.min() : center.offset(-width() / 2, -kind.sizeY / 2, -depth() / 2);
    }
    public BlockPos max() {
        if (corona != null) return corona.max();
        return array != null ? array.max() : center.offset(width() / 2, kind.sizeY / 2, depth() / 2);
    }

    /** On an empty site use the builder's second-layer terminal, facing out. Prefer a real core on existing builds. */
    public static StructureGuide locate(Level level, ArmoryMegastructures.Part anchor, BlockPos pos, Direction front) {
        var kind = anchor.family.kind;
        if (kind == MegastructureKind.CORONA) {
            if (anchor.role != StructurePart.CONTROLLER) throw new IllegalArgumentException("Expected a Corona controller");
            // Formation follows the screen, even if the configurator hit a different face.
            // Keep the requested front for empty previews and to guide repairs of vertical screens.
            if (level.hasChunkAt(pos)) {
                var state = level.getBlockState(pos);
                if (state.is(anchor.block.get())) {
                    var facing = state.getValue(BlockStateProperties.FACING);
                    if (facing.getAxis().isHorizontal()) front = facing;
                }
            }
            var plan = CoronaGenerator.plan(CoronaGenerator.base(pos, front), front);
            return new StructureGuide(kind, plan.center(), plan.rotated(), front, null, plan);
        }
        if (!front.getAxis().isHorizontal()) throw new IllegalArgumentException("Expected a horizontal front");
        boolean rotated = kind == MegastructureKind.SYNTHESIS && front.getAxis() == Direction.Axis.X;
        if (anchor.role == StructurePart.CORE) {
            var preferred = new StructureGuide(kind, pos.immutable(), rotated, front);
            if (kind != MegastructureKind.SYNTHESIS) return preferred;
            // Either long axis is legal. Existing accelerators and walls take precedence over viewing direction.
            var other = new StructureGuide(kind, pos.immutable(), !rotated, front);
            return other.fit(level) > preferred.fit(level) ? other : preferred;
        }
        if (anchor.role != StructurePart.CONTROLLER) throw new IllegalArgumentException("Expected controller or core");
        var expected = pos.relative(front.getOpposite(), kind.sizeZ / 2).above(kind.sizeY / 2 - 1);
        var best = new StructureGuide(kind, expected, rotated, front);
        double distance = Double.MAX_VALUE;
        var core = anchor.family.get(StructurePart.CORE).block.get();
        int h = kind.sizeY / 2, r = Math.max(kind.sizeX, kind.sizeZ) / 2;
        for (var candidate : BlockPos.betweenClosed(pos.offset(-r, -h, -r), pos.offset(r, h, r))) {
            if (!level.hasChunkAt(candidate) || !level.getBlockState(candidate).is(core)) continue;
            var normal = new StructureGuide(kind, candidate.immutable(), rotated, front);
            var alternate = new StructureGuide(kind, normal.center, !rotated, front);
            boolean fits = normal.wall(pos);
            boolean fitsOther = kind == MegastructureKind.SYNTHESIS && alternate.wall(pos);
            if (fits || fitsOther) {
                double d = candidate.distSqr(expected);
                if (d < distance) {
                    best = fitsOther && (!fits || alternate.fit(level) > normal.fit(level)) ? alternate : normal;
                    distance = d;
                }
            }
        }
        return best;
    }

    public boolean frontRow(BlockPos pos) {
        if (corona != null) {
            int offset = Math.abs(pos.get(front.getClockWise().getAxis()) - center.get(front.getClockWise().getAxis()));
            return pos.getY() == corona.base().getY() + 1 && corona.side(pos) == front && (offset == 3 || offset == 5);
        }
        if (array != null) {
            BlockPos terminal = array.base().relative(front, 9);
            return pos.getY() == terminal.getY() && pos.get(front.getAxis()) == terminal.get(front.getAxis())
                  && !pos.equals(terminal) && pos.distManhattan(terminal) <= 3;
        }
        int span = front.getAxis() == Direction.Axis.X ? width() : depth();
        return pos.getY() == center.getY() - kind.sizeY / 2 + 1 && pos.get(front.getAxis()) - center.get(front.getAxis())
              == front.getAxisDirection().getStep() * (span / 2);
    }

    private boolean wall(BlockPos pos) {
        var local = pos.subtract(min());
        int x = local.getX(), y = local.getY(), z = local.getZ();
        return x >= 0 && x < width() && z >= 0 && z < depth() && y >= 0 && y < kind.sizeY && kind.edges(x, y, z, rotated) == 1;
    }

    private boolean focusSlot(BlockPos local) {
        return kind == MegastructureKind.SYNTHESIS && SynthesisCoils.slot(local, rotated) >= 0;
    }

    private int fit(Level level) {
        var min = min();
        int score = 0;
        for (var p : BlockPos.betweenClosed(min, max())) {
            if (!level.hasChunkAt(p)) continue;
            var role = part(level.getBlockState(p));
            if (role == null) continue;
            var local = p.subtract(min);
            if (role.internal) {
                var internal = kind.internals(rotated).get(local);
                if (internal != null && internal.role() == role || role == StructurePart.FOCUS_COIL && focusSlot(local)) score++;
            } else if (kind.edges(local.getX(), local.getY(), local.getZ(), rotated) > 0) score++;
        }
        return score;
    }

    private @Nullable StructurePart part(BlockState state) {
        return state.getBlock() instanceof ArmoryStructureBlock block && block.part.family.kind == kind ? block.part.role : null;
    }

    public enum Problem { MISSING, REPLACE, TURN, CLEAR, DUPLICATE }
    public enum Status { LOADED, UNLOADED, OUTSIDE }

    /** Regular wall slots are flexible. The generator's side windows require native reactor glass. */
    public record Issue(BlockPos pos, Problem problem, @Nullable StructurePart required, @Nullable Direction facing,
                        boolean flexibleWall) {
        public Issue(BlockPos pos, Problem problem, @Nullable StructurePart required, @Nullable Direction facing) {
            this(pos, problem, required, facing, required == StructurePart.GLASS);
        }

        public boolean accepts(StructurePart held) {
            return problem == Problem.MISSING && (held == required || flexibleWall && !held.internal && !held.lunar()
                  && held != StructurePart.CONTROLLER);
        }
    }

    /** Optional projections never contribute to the required count or block completion. */
    public record Report(Status status, int placed, int total, int ports, List<Issue> issues, List<Issue> optional) {
        public Report(Status status, int placed, int total, int ports, List<Issue> issues) {
            this(status, placed, total, ports, issues, List.of());
        }

        public boolean complete() { return status == Status.LOADED && issues.isEmpty(); }
    }

    /** Never interpret absent client chunks as air, even when checking a partially built wall. */
    public Report inspect(Level level) {
        return inspect(level, null);
    }

    public Report inspect(Level level, @Nullable StructurePart held) {
        var min = min();
        var max = max();
        if (level.isOutsideBuildHeight(min) || level.isOutsideBuildHeight(max)
              || !level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)) {
            return new Report(Status.OUTSIDE, 0, 0, 0, List.of());
        }
        if (!level.hasChunksAt(min, max)) return new Report(Status.UNLOADED, 0, 0, 0, List.of());

        if (corona != null) {
            var missing = new ArrayList<Issue>();
            int correct = 0, count = 0;
            for (var cell : corona.cells()) {
                var state = level.getBlockState(cell.pos());
                if (cell.matches(state)) {
                    correct++;
                    if (cell.role() == StructurePart.PORT) count++;
                } else {
                    var problem = state.isAir() ? Problem.MISSING : part(state) == cell.role() ? Problem.TURN : Problem.REPLACE;
                    missing.add(new Issue(cell.pos(), problem, cell.role(), cell.facing(), false));
                }
            }
            for (var pos : corona.clearance()) {
                if (!level.isEmptyBlock(pos)) missing.add(new Issue(pos, Problem.CLEAR, null, null));
            }
            if (missing.isEmpty()) {
                BlockPos extra = corona.firstExtra(level);
                if (extra != null) missing.add(new Issue(extra, Problem.CLEAR, null, null));
            }
            return new Report(Status.LOADED, correct, corona.cells().size(), count, List.copyOf(missing));
        }
        if (array != null) {
            var missing = new ArrayList<Issue>();
            int correct = 0, count = 0;
            for (var cell : array.cells()) {
                var state = level.getBlockState(cell.pos());
                if (cell.matches(state)) {
                    correct++;
                    if (part(state) == StructurePart.PORT) count++;
                } else {
                    var required = cell.portSlot() && (held == StructurePart.PORT || held == StructurePart.CASING) ? held : cell.role();
                    var problem = state.isAir() ? Problem.MISSING : part(state) == required ? Problem.TURN : Problem.REPLACE;
                    missing.add(new Issue(cell.pos(), problem, required, cell.facing()));
                }
            }
            for (var offset : LunarArray.clearance()) {
                var pos = array.base().offset(offset);
                if (!level.isEmptyBlock(pos)) missing.add(new Issue(pos, Problem.CLEAR, null, null));
            }
            return new Report(Status.LOADED, correct, array.cells().size(), count, List.copyOf(missing));
        }
        var internals = kind.internals(rotated);
        int total = width() * depth() * kind.sizeY - (width() - 2) * (depth() - 2) * (kind.sizeY - 2) + internals.size();
        int placed = 0, ports = 0;
        boolean controller = false;
        var issues = new ArrayList<Issue>();
        boolean showCoils = kind == MegastructureKind.SYNTHESIS && held == StructurePart.FOCUS_COIL;
        List<Issue> optional = showCoils ? new ArrayList<>() : List.of();
        BlockPos.MutableBlockPos local = new BlockPos.MutableBlockPos();
        for (var pos : BlockPos.betweenClosed(min, max)) {
            var state = level.getBlockState(pos);
            var actual = part(state);
            local.set(pos.getX() - min.getX(), pos.getY() - min.getY(), pos.getZ() - min.getZ());
            int edges = kind.edges(local.getX(), local.getY(), local.getZ(), rotated);
            StructurePart required;
            Direction facing = null;
            if (edges == 0) {
                var expected = internals.get(local);
                if (expected == null) {
                    if (state.isAir()) {
                        if (showCoils && focusSlot(local)) optional.add(new Issue(pos.immutable(), Problem.MISSING, StructurePart.FOCUS_COIL, null));
                    } else if (actual != StructurePart.FOCUS_COIL || !focusSlot(local)) {
                        issues.add(new Issue(pos.immutable(), Problem.CLEAR, null, null));
                    }
                    continue;
                }
                required = expected.role();
                if (required != StructurePart.CORE) facing = expected.facing();
            } else if (edges == 1) {
                if (actual == StructurePart.CONTROLLER) {
                    if (controller) issues.add(new Issue(pos.immutable(), Problem.DUPLICATE, StructurePart.GLASS, null));
                    else placed++;
                    controller = true;
                    continue;
                }
                if (actual == StructurePart.CASING || actual == StructurePart.GLASS || actual == StructurePart.PORT) {
                    if (actual == StructurePart.PORT) ports++;
                    placed++;
                    continue;
                }
                required = StructurePart.GLASS;
            } else {
                required = StructurePart.CASING;
            }
            if (actual != required) {
                issues.add(new Issue(pos.immutable(), state.isAir() ? Problem.MISSING : Problem.REPLACE, required, facing));
            } else if (facing != null && state.getValue(BlockStateProperties.FACING) != facing) {
                issues.add(new Issue(pos.immutable(), Problem.TURN, required, facing));
            } else placed++;
        }
        // Suggest an available wall slot. A terminal already placed on any legal face is equally valid.
        if (!controller) {
            int half = (front.getAxis() == Direction.Axis.X ? width() : depth()) / 2;
            var preferred = center.relative(front, half).below(kind.sizeY / 2 - 1);
            int index = -1;
            for (int i = 0; i < issues.size(); i++) {
                var issue = issues.get(i);
                if (issue.required == StructurePart.GLASS && (index < 0 || issue.pos.equals(preferred))) index = i;
            }
            if (index < 0) {
                issues.add(new Issue(preferred, Problem.REPLACE, StructurePart.CONTROLLER, null));
                placed--;
            } else {
                var issue = issues.get(index);
                issues.set(index, new Issue(issue.pos, issue.problem, StructurePart.CONTROLLER, null));
            }
        }
        return new Report(Status.LOADED, placed, total, ports, List.copyOf(issues), List.copyOf(optional));
    }
}
