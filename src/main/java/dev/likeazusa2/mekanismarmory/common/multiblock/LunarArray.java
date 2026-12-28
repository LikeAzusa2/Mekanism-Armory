package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;

/** One sparse template shared by construction, validation and guidance. South is the service side. */
public final class LunarArray {
    private static final List<Cell> CELLS = new ArrayList<>();
    private static final List<BlockPos> CLEAR = new ArrayList<>();
    public static final int RADIUS = 12, HEIGHT = 17;
    private static final int DISK_Y = 8, DISK_RADIUS = 10, CORE_RADIUS = 3, CORE_HALF_HEIGHT = 2;
    static {
        row(0, -9, ".........BBBBBBB.........");
        row(0, -8, ".......BBBBBBBBBBB.......");
        row(0, -7, "......BBB...B...BBB......");
        row(0, -6, ".....BBB....B....BBB.....");
        row(0, -5, "....BB.BB...B...BB.BB....");
        row(0, -4, "....BB..BB..B..BB..BB....");
        row(0, -3, "...BB....BB.B.BB....BB...");
        row(0, -2, "...BB.....BBBBB.....BB...");
        row(0, -1, "...BB.....BBBBB.....BB...");
        row(0, 0, "...BBBBBBBBBBBBBBBBBBB...");
        row(0, 1, "...BB.....BBBBB.....BB...");
        row(0, 2, "...BB.....BBBBB.....BB...");
        row(0, 3, "...BB....BB.B.BB....BB...");
        row(0, 4, "....BB..BB..B..BB..BB....");
        row(0, 5, "....BB.BB...B...BB.BB....");
        row(0, 6, ".....BBB....B....BBB.....");
        row(0, 7, "......BBB...B...BBB......");
        row(0, 8, ".......BBBBBBBBBBB.......");
        // All six sockets accept casing or a universal port. Uppercase P is pre-equipped by the builder.
        row(0, 9, ".........PpPBPpP.........");
        row(1, -7, ".......S.........S.......");
        row(1, -2, "...........BBB...........");
        row(1, -1, "..........BBBBB..........");
        row(1, 0, "...S......BBBBB......S...");
        row(1, 1, "..........BBBBB..........");
        row(1, 2, "...........BBB...........");
        row(1, 7, ".......S.........S.......");
        row(2, -7, ".......S.........S.......");
        row(2, 0, "...S........S........S...");
        row(2, 7, ".......S.........S.......");
        row(3, -7, ".......S.........S.......");
        row(3, 0, "...S........S........S...");
        row(3, 7, ".......S.........S.......");
        row(4, -8, ".......S.........S.......");
        row(4, -7, ".......S.........S.......");
        row(4, 0, "..SS........K........SS..");
        row(4, 7, ".......S.........S.......");
        row(4, 8, ".......S.........S.......");
        row(5, -8, "......SS.........SS......");
        row(5, 0, "..S...................S..");
        row(5, 8, "......SS.........SS......");
        row(6, -9, "......S...........S......");
        row(6, -8, "......S...........S......");
        row(6, 0, ".SS...................SS.");
        row(6, 8, "......S...........S......");
        row(6, 9, "......S...........S......");
        row(7, -9, ".....SS...........SS.....");
        row(7, 0, "SS.....................SS");
        row(7, 9, ".....SS...........SS.....");
        row(8, -12, ".........RRRRRRR.........");
        row(8, -11, ".......RRR.....RRR.......");
        row(8, -10, ".....RRR.........RRR.....");
        row(8, -9, "....RE.............ER....");
        row(8, -8, "...RR...............RR...");
        row(8, -7, "...R.................R...");
        row(8, -5, ".RR...................RR.");
        row(8, -4, ".R.....................R.");
        row(8, -3, "RR.....................RR");
        row(8, -2, "R.......................R");
        row(8, -1, "R.......................R");
        row(8, 0, "E.......................E");
        row(8, 1, "R.......................R");
        row(8, 2, "R.......................R");
        row(8, 3, "RR.....................RR");
        row(8, 4, ".R.....................R.");
        row(8, 5, ".RR...................RR.");
        row(8, 6, "..R...................R..");
        row(8, 7, "..RR.................RR..");
        row(8, 8, "...RR...............RR...");
        row(8, 9, "....RE.............ER....");
        row(8, 10, ".....RRR.........RRR.....");
        row(8, 11, ".......RRR.....RRR.......");
        row(8, 12, ".........R.....R.........");
        row(9, -5, ".A.....................A.");
        row(10, -5, ".A.....................A.");
        row(11, -5, ".AA...................AA.");
        row(12, -5, "..AA.................AA..");
        row(13, -5, "...AA...............AA...");
        row(14, -5, "....AAA...........AAA....");
        row(15, -5, "......AAA.......AAA......");
        row(16, -5, "........AAA...AAA........");
        for (int y = DISK_Y - CORE_HALF_HEIGHT; y <= DISK_Y + CORE_HALF_HEIGHT; y++) {
            int r = y == DISK_Y ? DISK_RADIUS : CORE_RADIUS;
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                if (inClearance(x, y, z)) CLEAR.add(new BlockPos(x, y, z));
            }
        }
    }
    static boolean inClearance(int x, int y, int z) {
        int radius = y == DISK_Y ? DISK_RADIUS : CORE_RADIUS;
        return Math.abs(y - DISK_Y) <= CORE_HALF_HEIGHT && x * x + z * z <= radius * radius;
    }

    public static AABB fieldBounds(BlockPos base) {
        BlockPos center = base.above(DISK_Y);
        return new AABB(center.getX() - DISK_RADIUS, center.getY() - CORE_HALF_HEIGHT, center.getZ() - DISK_RADIUS,
              center.getX() + DISK_RADIUS + 1, center.getY() + CORE_HALF_HEIGHT + 1, center.getZ() + DISK_RADIUS + 1);
    }

    // Called after the fieldBounds query. The nearest overlapping cell decides whether any
    // clearance cell touches the body, including a tall creature crossing the disk with its head.
    public static boolean touchesField(BlockPos base, AABB box) {
        int disk = base.getY() + DISK_Y;
        int radius = box.maxY > disk && box.minY < disk + 1 ? DISK_RADIUS : CORE_RADIUS;
        int x = nearestCell(base.getX(), box.minX, box.maxX);
        int z = nearestCell(base.getZ(), box.minZ, box.maxZ);
        return x * x + z * z <= radius * radius;
    }

    private static int nearestCell(int center, double min, double max) {
        return Math.max(0, Math.max(Mth.floor(min) - center, center + 1 - Mth.ceil(max)));
    }

    private static void row(int y, int z, String pattern) {
        for (int i = 0; i < pattern.length(); i++) {
            int x = i - RADIUS;
            if (pattern.charAt(i) == '.') continue;
            StructurePart role = switch (pattern.charAt(i)) {
                case 'B', 'p' -> StructurePart.CASING;
                case 'P' -> StructurePart.PORT;
                case 'K' -> StructurePart.CORE;
                case 'S' -> StructurePart.SUPPORT;
                case 'R' -> StructurePart.COLLECTION;
                case 'A' -> StructurePart.CONSTRAINT;
                case 'E' -> StructurePart.ARRAY_EMITTER;
                default -> throw new IllegalArgumentException(pattern);
            };
            CELLS.add(new Cell(new BlockPos(x, y, z), role, null, null, pattern.charAt(i) == 'p' || role == StructurePart.PORT));
        }
    }

    public static boolean segment(ItemStack stack) {
        return stack.getItem() instanceof BlockItem item && item.getBlock() instanceof ArmoryStructureBlock block && block.part.role.segment();
    }

    public record Cell(BlockPos pos, StructurePart role, @Nullable Direction facing, @Nullable ArmoryPortMode mode, boolean portSlot) {
        public BlockState state() {
            var state = ArmoryMegastructures.family(MegastructureKind.CONDENSER).get(role).block.get().defaultBlockState();
            return facing == null ? state : state.setValue(BlockStateProperties.FACING, facing);
        }
        public boolean matches(BlockState state) {
            if (!(state.getBlock() instanceof ArmoryStructureBlock block) || block.part.family.kind != MegastructureKind.CONDENSER) return false;
            if (portSlot) return block.part.role == StructurePart.CASING || block.part.role == StructurePart.PORT;
            return block.part.role == role && (role != StructurePart.ARRAY_EMITTER || state.getValue(BlockStateProperties.FACING) == facing);
        }
    }

    public record Plan(BlockPos base, Direction front, List<Cell> cells) {
        public boolean matches(Cell cell, BlockState state) {
            return cell.matches(state) || cell.role == StructurePart.CASING
                  && state.is(ArmoryMegastructures.family(MegastructureKind.CONDENSER).get(StructurePart.CONTROLLER).block.get())
                  && cell.pos.equals(base.relative(front, 9));
        }
        public BlockPos min() { return base.offset(-RADIUS, 0, -RADIUS); }
        public BlockPos max() { return base.offset(RADIUS, HEIGHT - 1, RADIUS); }
    }
    public static int frameSize() { return CELLS.size() - 1; }
    public static List<BlockPos> clearance() { return CLEAR; }
    public static Plan plan(BlockPos base, Direction front) {
        List<Cell> result = new ArrayList<>(CELLS.size());
        Direction east = front.getCounterClockWise();
        for (Cell local : CELLS) {
            int x = local.pos.getX(), z = local.pos.getZ();
            BlockPos pos = base.relative(east, x).relative(front, z).above(local.pos.getY());
            Direction facing = switch (local.role) {
                case ARRAY_EMITTER -> z == 0 ? (x > 0 ? east.getOpposite() : east) : (z > 0 ? front.getOpposite() : front);
                default -> null;
            };
            ArmoryPortMode mode = local.role != StructurePart.PORT ? null : switch (x) {
                case -3 -> ArmoryPortMode.ENERGY_INPUT;
                case -1 -> ArmoryPortMode.PRIMARY_INPUT;
                case 1 -> ArmoryPortMode.SECONDARY_INPUT;
                default -> ArmoryPortMode.CHEMICAL_OUTPUT;
            };
            result.add(new Cell(pos, local.role, facing, mode, local.portSlot));
        }
        return new Plan(base, front, List.copyOf(result));
    }
    private LunarArray() {}
}
