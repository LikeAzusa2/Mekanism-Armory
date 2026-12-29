package dev.likeazusa2.mekanismarmory.common.multiblock;

import static dev.likeazusa2.mekanismarmory.common.multiblock.StructureClearance.isClear;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Creative test construction from the same internal templates used by native validation. */
public final class ArmoryStructureBuilder {
    private ArmoryStructureBuilder() { }

    /** Anchor is the front lower-edge centre. The structure extends away from the player. */
    public static Result build(ServerLevel level, Player player, MegastructureKind kind, BlockPos anchor, Direction forward) {
        return build(level, player, kind, anchor, forward, false);
    }

    public static Result build(ServerLevel level, Player player, MegastructureKind kind, BlockPos anchor, Direction forward, boolean lunar) {
        if (!player.isCreative() || player.isSpectator()) return new Result(false, "creative_only", anchor);
        if (!forward.getAxis().isHorizontal()) throw new IllegalArgumentException("Builder direction must be horizontal");
        Map<BlockPos, Placement> plan;
        if (kind == MegastructureKind.CORONA) {
            var front = forward.getOpposite();
            var corona = CoronaGenerator.plan(CoronaGenerator.base(anchor.above(), front), front);
            if (level.isOutsideBuildHeight(corona.min()) || level.isOutsideBuildHeight(corona.max())
                  || !level.getWorldBorder().isWithinBounds(corona.min()) || !level.getWorldBorder().isWithinBounds(corona.max())) {
                return new Result(false, "bounds", anchor);
            }
            for (var pos : corona.clearance()) {
                if (!level.hasChunkAt(pos)) return new Result(false, "unloaded", pos);
                if (!isClear(level.getBlockState(pos))) return new Result(false, "occupied", pos);
            }
            var extra = corona.firstExtra(level);
            if (extra != null) return new Result(false, "occupied", extra);
            plan = new LinkedHashMap<>();
            for (var cell : corona.cells()) plan.put(cell.pos(), new Placement(cell.pos(), cell.state(), cell.mode()));
        } else if (lunar && kind == MegastructureKind.CONDENSER) {
            plan = new LinkedHashMap<>();
            var array = LunarArray.plan(anchor.relative(forward, 12), forward.getOpposite());
            for (var cell : array.cells()) plan.put(cell.pos(), new Placement(cell.pos(), cell.state(), cell.mode()));
            for (var offset : LunarArray.clearance()) {
                BlockPos pos = array.base().offset(offset);
                if (!level.hasChunkAt(pos)) return new Result(false, "unloaded", pos);
                if (!isClear(level.getBlockState(pos))) return new Result(false, "occupied", pos);
            }
        } else plan = plan(kind, anchor, forward);
        // Validate the complete volume before placing even the first block; existing inventories are never replaced.
        for (var it = plan.values().iterator(); it.hasNext();) {
            var placement = it.next();
            BlockPos pos = placement.pos;
            if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) return new Result(false, "bounds", pos);
            if (!level.hasChunkAt(pos)) return new Result(false, "unloaded", pos);
            if (!level.mayInteract(player, pos)) return new Result(false, "protected", pos);
            BlockState existing = level.getBlockState(pos);
            // Keep an installed upgrade and its block entity. Never supply free coils or accept them outside the slots.
            if (placement.focusSlot && existing.is(ArmoryMegastructures.family(kind).get(StructurePart.FOCUS_COIL).block.get())) {
                it.remove();
                continue;
            }
            if (existing.hasBlockEntity() || !existing.canBeReplaced()) return new Result(false, "occupied", pos);
        }
        for (var placement : plan.values()) {
            if (!level.getBlockState(placement.pos).equals(placement.state)) level.setBlockAndUpdate(placement.pos, placement.state);
        }
        for (var placement : plan.values()) {
            if (placement.portMode != null) {
                if (!(level.getBlockEntity(placement.pos) instanceof ArmoryMultiblockTile port)) {
                    throw new IllegalStateException("Builder port did not create its registered tile at " + placement.pos);
                }
                port.setPortMode(placement.portMode, false);
            }
        }
        // Native world ticks perform formation. Do not force formed state or seed a temporary inventory.
        return new Result(true, "built", lunar && kind == MegastructureKind.CONDENSER ? anchor.relative(forward, 3) : anchor.above());
    }

    public static Result processing(ServerLevel level, Player player, CodexPlan.Kind kind, BlockPos anchor, Direction forward) {
        if (!player.isCreative() || player.isSpectator()) return new Result(false, "creative_only", anchor);
        if (!kind.adjustable()) throw new IllegalArgumentException("Expected a processing structure");
        var plan = new CodexPlan(new CodexPlan.Spec(kind, kind.max, true, forward.getOpposite()));
        // Preflight both the shell and required empty spaces before touching the world.
        for (var cell : plan.cells) {
            var pos = anchor.offset(cell.pos());
            var failure = check(level, player, pos, false);
            if (failure != null) return failure;
        }
        for (var offset : plan.clear) {
            var failure = check(level, player, anchor.offset(offset), true);
            if (failure != null) return failure;
        }
        for (var cell : plan.cells) level.setBlockAndUpdate(anchor.offset(cell.pos()), cell.state());
        return new Result(true, "built", anchor);
    }

    private static Result check(ServerLevel level, Player player, BlockPos pos, boolean empty) {
        if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)) return new Result(false, "bounds", pos);
        if (!level.hasChunkAt(pos)) return new Result(false, "unloaded", pos);
        if (!level.mayInteract(player, pos)) return new Result(false, "protected", pos);
        var state = level.getBlockState(pos);
        return state.hasBlockEntity() || !(empty ? isClear(state) : state.canBeReplaced()) ? new Result(false, "occupied", pos) : null;
    }

    /** Read-only shell template, including the same maintenance access, ports and inward-facing coils as the builder. */
    public static void preview(MegastructureKind kind, Direction forward, boolean full,
          java.util.function.BiConsumer<BlockPos, BlockState> output) {
        if (kind == MegastructureKind.CORONA || !forward.getAxis().isHorizontal()) throw new IllegalArgumentException();
        for (var placement : plan(kind, BlockPos.ZERO, forward).values()) {
            output.accept(placement.pos, full && placement.focusSlot
                  ? ArmoryMegastructures.family(kind).get(StructurePart.FOCUS_COIL).block.get().defaultBlockState()
                  : placement.state);
        }
    }

    private static Map<BlockPos, Placement> plan(MegastructureKind kind, BlockPos anchor, Direction forward) {
        var parts = ArmoryMegastructures.family(kind);
        Map<BlockPos, Placement> result = new LinkedHashMap<>();
        for (int x = 0; x < kind.sizeX; x++) for (int y = 0; y < kind.sizeY; y++) for (int z = 0; z < kind.sizeZ; z++) {
            int edges = kind.edges(x, y, z, false);
            BlockState state = edges == 0 ? Blocks.AIR.defaultBlockState()
                  : parts.get(edges >= 2 ? StructurePart.CASING : StructurePart.GLASS).block.get().defaultBlockState();
            put(result, kind, anchor, forward, new BlockPos(x, y, z), state, null);
        }
        for (var entry : kind.internals(false).entrySet()) {
            var internal = entry.getValue();
            var state = parts.get(internal.role()).block.get().defaultBlockState()
                  .setValue(BlockStateProperties.FACING, rotate(internal.facing(), forward));
            put(result, kind, anchor, forward, entry.getKey(), state, null);
        }
        int centre = kind.sizeX / 2;
        put(result, kind, anchor, forward, new BlockPos(centre, 1, 0),
              parts.get(StructurePart.CASING).block.get().defaultBlockState(), null);
        port(result, kind, anchor, forward, centre - 2, 1, ArmoryPortMode.ENERGY_INPUT);
        port(result, kind, anchor, forward, centre - 1, 1, ArmoryPortMode.PRIMARY_INPUT);
        if (kind != MegastructureKind.SYNTHESIS) port(result, kind, anchor, forward, centre + 1, 1, ArmoryPortMode.SECONDARY_INPUT);
        port(result, kind, anchor, forward, centre + 2, 1,
              kind == MegastructureKind.FUSION ? ArmoryPortMode.CATALYST_INPUT : ArmoryPortMode.CHEMICAL_OUTPUT);
        if (kind == MegastructureKind.FUSION) port(result, kind, anchor, forward, centre, 2, ArmoryPortMode.ENERGY_OUTPUT);
        return result;
    }

    private static void port(Map<BlockPos, Placement> result, MegastructureKind kind, BlockPos anchor, Direction forward,
          int x, int y, ArmoryPortMode mode) {
        put(result, kind, anchor, forward, new BlockPos(x, y, 0),
              ArmoryMegastructures.family(kind).get(StructurePart.PORT).block.get().defaultBlockState(), mode);
    }

    private static void put(Map<BlockPos, Placement> result, MegastructureKind kind, BlockPos anchor, Direction forward,
          BlockPos local, BlockState state, ArmoryPortMode mode) {
        BlockPos pos = anchor.relative(forward.getCounterClockWise(), local.getX() - kind.sizeX / 2)
              .above(local.getY()).relative(forward, local.getZ());
        // local is still in the unrotated template. pos already includes the player's build direction.
        boolean focusSlot = kind == MegastructureKind.SYNTHESIS && state.isAir() && SynthesisCoils.slot(local, false) >= 0;
        result.put(pos, new Placement(pos, state, mode, focusSlot));
    }

    private static Direction rotate(Direction direction, Direction forward) {
        return switch (direction) {
            case SOUTH -> forward;
            case NORTH -> forward.getOpposite();
            case EAST -> forward.getCounterClockWise();
            case WEST -> forward.getClockWise();
            default -> direction;
        };
    }

    private record Placement(BlockPos pos, BlockState state, ArmoryPortMode portMode, boolean focusSlot) {
        Placement(BlockPos pos, BlockState state, ArmoryPortMode portMode) {
            this(pos, state, portMode, false);
        }
    }
    public record Result(boolean success, String message, BlockPos pos) { }
}
