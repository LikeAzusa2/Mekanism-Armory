package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import mekanism.common.lib.multiblock.IStructuralMultiblock;
import mekanism.common.lib.multiblock.Structure;
import mekanism.generators.common.registries.GeneratorsBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/** Shared by the server validator, configurator overlay and creative test builder. */
public final class CoronaGenerator {
    public static final int CENTER_Y = 12;
    private static final int RADIUS = 10, HALF_DEPTH = 4, HEIGHT = 23;
    private static final int FIELD_RADIUS = 5, FIELD_DEPTH = 2;
    private static final List<Cell> TEMPLATE = new ArrayList<>();
    private static final List<BlockPos> CLEARANCE = new ArrayList<>();
    private static final List<BlockPos> BORDER;

    static {
        // Local X increases to the right when standing in front. Positive Z is behind the controller.
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = -RADIUS; x <= RADIUS; x++) {
                for (int z = -HALF_DEPTH; z <= HALF_DEPTH; z++) {
                    StructurePart role = role(x, y, z);
                    if (role != null) {
                        ArmoryPortMode mode = role == StructurePart.PORT ? port(x, z) : null;
                        TEMPLATE.add(new Cell(new BlockPos(x, y, z), role, null, mode));
                    } else if (inField(x, y - CENTER_Y, z)) {
                        CLEARANCE.add(new BlockPos(x, y, z));
                    }
                }
            }
        }
        var border = new LinkedHashSet<BlockPos>();
        for (Cell cell : TEMPLATE) {
            for (Direction direction : Direction.values()) border.add(cell.pos.relative(direction));
        }
        for (Cell cell : TEMPLATE) border.remove(cell.pos);
        BORDER = List.copyOf(border);
    }

    /** Local template lookup, also used once when baking the exposed bridge strips. */
    public static @Nullable StructurePart role(int x, int y, int z) {
        int a = Math.abs(x), h = Math.abs(y - CENTER_Y), d = Math.abs(z);
        if (y < 2 && a <= 8 && a + d <= 10) {
            if (y == 1 && d == HALF_DEPTH && (a == 3 || a == 5)) return StructurePart.PORT;
            return StructurePart.CASING;
        }
        if (d == 3) {
            if (a == 6 && y <= 3) return StructurePart.CASING;
            int r2 = a * a + h * h;
            if (r2 >= 72 && r2 <= 110) return StructurePart.INDUCTION_RING;
        }
        int u = Math.max(a, h), v = Math.min(a, h);
        if (d <= 2 && (u == 9 && v <= 1 || u <= 7 && v >= 6)) return StructurePart.ENERGY_BRIDGE;
        // A one-block stepped window connects each axial bridge to its diagonal neighbour.
        // All six columns are backed by ring blocks at both ends of the five-block span.
        if (d <= 2 && (u == 9 && v >= 2 && v <= 4 || u == 8 && v >= 4 && v <= 6)) return StructurePart.GLASS;
        if (d == 0) {
            if (u == 8 && v == 0 || u == 6 && v == 5) return StructurePart.ENERGY_BRIDGE;
            if (u == 7 && v == 0 || u == 5 && v == 5) return StructurePart.FOCUSING_POLE;
        }
        return null;
    }

    private static ArmoryPortMode port(int x, int z) {
        if (z == -HALF_DEPTH && x == -5) return ArmoryPortMode.PRIMARY_INPUT;
        if (z == -HALF_DEPTH && x == -3) return ArmoryPortMode.ENERGY_INPUT;
        return ArmoryPortMode.ENERGY_OUTPUT;
    }

    public record Cell(BlockPos pos, StructurePart role, @Nullable Direction facing, @Nullable ArmoryPortMode mode) {
        public BlockState state() {
            if (role == StructurePart.GLASS) return GeneratorsBlocks.REACTOR_GLASS.get().defaultBlockState();
            var state = ArmoryMegastructures.family(MegastructureKind.CORONA).get(role).block.get().defaultBlockState();
            return facing == null ? state : state.setValue(BlockStateProperties.FACING, facing);
        }

        public boolean matches(BlockState state) {
            if (role == StructurePart.GLASS) return state.is(GeneratorsBlocks.REACTOR_GLASS.get());
            return state.getBlock() instanceof ArmoryStructureBlock block && block.part.family.kind == MegastructureKind.CORONA
                  && block.part.role == role && (facing == null || state.getValue(BlockStateProperties.FACING) == facing);
        }
    }

    public record Plan(BlockPos base, Direction front, List<Cell> cells, List<BlockPos> clearance) {
        public boolean matches(Cell cell, BlockState state) {
            return cell.matches(state) || cell.role == StructurePart.CASING
                  && state.is(ArmoryMegastructures.family(MegastructureKind.CORONA).get(StructurePart.CONTROLLER).block.get())
                  && cell.pos.equals(base.above().relative(front, 4)) && state.getValue(BlockStateProperties.FACING) == front;
        }
        public boolean rotated() { return front.getAxis() == Direction.Axis.X; }
        public BlockPos min() { return base.offset(rotated() ? -HALF_DEPTH : -RADIUS, 0, rotated() ? -RADIUS : -HALF_DEPTH); }
        public BlockPos max() { return base.offset(rotated() ? HALF_DEPTH : RADIUS, HEIGHT - 1, rotated() ? RADIUS : HALF_DEPTH); }
        public BlockPos center() { return base.above(CENTER_Y); }
        public Direction side(BlockPos pos) {
            return pos.get(front.getAxis()) == base.get(front.getAxis()) + HALF_DEPTH * front.getAxisDirection().getStep()
                  ? front : front.getOpposite();
        }

        /** An adjacent piece joins Mekanism's graph and invalidates an otherwise exact template. */
        @Nullable BlockPos firstExtra(Level level) {
            Direction right = front.getCounterClockWise();
            var pos = new BlockPos.MutableBlockPos();
            for (BlockPos offset : BORDER) {
                pos.set(base).move(right, offset.getX()).move(front, -offset.getZ()).move(Direction.UP, offset.getY());
                if (level.hasChunkAt(pos) && level.getBlockState(pos).getBlock() instanceof ArmoryStructureBlock block
                      && block.part.family.kind == MegastructureKind.CORONA) return pos.immutable();
            }
            return null;
        }

        public ArmoryPortMode suggestedMode(BlockPos pos) {
            Direction right = front.getCounterClockWise();
            int x = pos.get(right.getAxis()) - base.get(right.getAxis());
            return port(x * right.getAxisDirection().getStep(), side(pos) == front ? -HALF_DEPTH : HALF_DEPTH);
        }
    }

    public static int frameSize() { return TEMPLATE.size(); }

    // The first pane on an old frame touches only metal, a replacement may touch only glass.
    // Invalidate an incomplete Corona once so Mekanism discovers all panes placed this tick.
    static void windowPlaced(Level level, BlockPos pos) {
        var manager = ArmoryMegastructures.family(MegastructureKind.CORONA).manager;
        var neighbor = new BlockPos.MutableBlockPos();
        for (var direction : Direction.values()) {
            neighbor.setWithOffset(pos, direction);
            if (!level.hasChunkAt(neighbor)) continue;
            Structure structure = switch (level.getBlockEntity(neighbor)) {
                case ArmoryMultiblockTile tile when tile.getManager() == manager -> tile.getStructure();
                case IStructuralMultiblock glass -> glass.getStructureMap().get(manager);
                case null, default -> null;
            };
            if (structure != null && structure.isValid() && structure.size() < frameSize() && !structure.contains(pos)) {
                structure.invalidate(level);
                return;
            }
        }
    }

    public static BlockPos base(BlockPos controller, Direction front) {
        return controller.below().relative(front.getOpposite(), HALF_DEPTH);
    }

    private static BlockPos place(BlockPos base, Direction front, BlockPos local) {
        return base.relative(front.getCounterClockWise(), local.getX()).relative(front, -local.getZ()).above(local.getY());
    }

    public static Plan plan(BlockPos base, Direction front) {
        if (!front.getAxis().isHorizontal()) throw new IllegalArgumentException("Expected a horizontal front");
        var cells = new ArrayList<Cell>(TEMPLATE.size());
        for (Cell cell : TEMPLATE) {
            cells.add(new Cell(place(base, front, cell.pos), cell.role,
                  null, cell.mode));
        }
        var clearance = new ArrayList<BlockPos>(CLEARANCE.size());
        for (BlockPos p : CLEARANCE) clearance.add(place(base, front, p));
        return new Plan(base.immutable(), front, List.copyOf(cells), List.copyOf(clearance));
    }

    // Beyond the cylinder, one extra air cell per ray separates each pole from the field.
    static boolean inField(int horizontal, int vertical, int depth) {
        if (Math.abs(depth) > FIELD_DEPTH) return false;
        if (horizontal * horizontal + vertical * vertical <= FIELD_RADIUS * FIELD_RADIUS) return true;
        if (depth != 0) return false;
        int x = Math.abs(horizontal), y = Math.abs(vertical);
        return x == 6 && y == 0 || x == 0 && y == 6 || x == 4 && y == 4;
    }

    static AABB fieldBounds(BlockPos center, boolean rotated) {
        return new AABB(center).inflate(rotated ? FIELD_DEPTH : 6, 6, rotated ? 6 : FIELD_DEPTH);
    }

    static boolean touchesField(BlockPos center, boolean rotated, AABB box) {
        int x = nearest(center.getX(), box.minX, box.maxX);
        int y = nearest(center.getY(), box.minY, box.maxY);
        int z = nearest(center.getZ(), box.minZ, box.maxZ);
        // Each quadrant contains all cells between any of its field cells and the center.
        return rotated ? inField(z, y, x) : inField(x, y, z);
    }

    private static int nearest(int center, double min, double max) {
        return Math.max(0, Math.max(Mth.floor(min) - center, center + 1 - Mth.ceil(max)));
    }

    private CoronaGenerator() { }
}
