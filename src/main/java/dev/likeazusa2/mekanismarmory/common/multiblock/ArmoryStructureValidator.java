package dev.likeazusa2.mekanismarmory.common.multiblock;

import static dev.likeazusa2.mekanismarmory.common.multiblock.StructureClearance.isClear;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import mekanism.common.lib.math.voxel.VoxelCuboid;
import mekanism.common.lib.multiblock.CuboidStructureValidator;
import mekanism.common.lib.multiblock.FormationProtocol.CasingType;
import mekanism.common.lib.multiblock.FormationProtocol.FormationResult;
import mekanism.common.lib.multiblock.Structure.Axis;
import mekanism.generators.common.registries.GeneratorsBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;

public final class ArmoryStructureValidator extends CuboidStructureValidator<ArmoryMultiblockData> {
    private final MegastructureKind kind;
    private boolean rotated;
    private long focusCoils;
    private LunarArray.Plan lunar;
    private CoronaGenerator.Plan corona;

    // Sparse frames have no designated starting tile. Mekanism already indexes occupied
    // planes during the graph merge, including narrow planes outside the solid base.
    private int extent(Axis axis, boolean max) {
        var minor = structure.getMinorAxisMap(axis);
        var major = structure.getMajorAxisMap(axis);
        if (minor.isEmpty()) return max ? major.lastIntKey() : major.firstIntKey();
        if (major.isEmpty()) return max ? minor.lastIntKey() : minor.firstIntKey();
        return max ? Math.max(minor.lastIntKey(), major.lastIntKey()) : Math.min(minor.firstIntKey(), major.firstIntKey());
    }

    private BlockPos base() {
        return new BlockPos((extent(Axis.X, false) + extent(Axis.X, true)) >> 1, extent(Axis.Y, false),
              (extent(Axis.Z, false) + extent(Axis.Z, true)) >> 1);
    }

    private boolean hasRole(BlockPos pos, StructurePart role) {
        return structure.getTile(pos) instanceof ArmoryMultiblockTile tile && ArmoryMegastructures.part(tile.getBlockState()).role == role;
    }

    private LunarArray.Plan findArray() {
        BlockPos base = base();
        for (var front : Direction.Plane.HORIZONTAL) {
            var terminal = base.relative(front, 9);
            if (hasRole(terminal, StructurePart.CONTROLLER)) return LunarArray.plan(base, front);
            for (int i = -3; i <= 3; i++) {
                if (i != 0 && hasRole(terminal.relative(front.getClockWise(), i), StructurePart.PORT)) {
                    return LunarArray.plan(base, front);
                }
            }
        }
        return LunarArray.plan(base, Direction.SOUTH);
    }

    private CoronaGenerator.Plan findCorona() {
        var base = base();
        var front = extent(Axis.X, true) - extent(Axis.X, false) == 8 ? Direction.EAST : Direction.SOUTH;
        // Preserve the front of existing builds. A symmetric casing-only base needs no facing.
        for (var side : java.util.List.of(front, front.getOpposite())) {
            var pos = base.above().relative(side, 4);
            if (hasRole(pos, StructurePart.CONTROLLER)) return CoronaGenerator.plan(base, side);
            if (structure.getTile(pos.relative(side.getClockWise(), 5)) instanceof ArmoryMultiblockTile port
                  && port.isPort() && port.mode() == ArmoryPortMode.PRIMARY_INPUT) front = side;
        }
        return CoronaGenerator.plan(base, front);
    }

    @Override
    public FormationResult validate(mekanism.common.lib.multiblock.FormationProtocol<ArmoryMultiblockData> protocol,
          Long2ObjectMap<ChunkAccess> chunks) {
        if (corona != null) {
            for (var cell : corona.cells()) {
                var state = mekanism.common.util.WorldUtils.getBlockState(world, chunks, cell.pos()).orElse(null);
                if (state == null || !corona.matches(cell, state)) return FormationResult.FAIL;
                var result = validateFrame(protocol, cell.pos(), state, getCasingType(state), false);
                if (!result.isFormed()) return result;
            }
            for (var pos : corona.clearance()) {
                var state = mekanism.common.util.WorldUtils.getBlockState(world, chunks, pos);
                if (state.isEmpty() || !isClear(state.get())) return FormationResult.FAIL;
            }
            return FormationResult.SUCCESS;
        }
        if (lunar == null) {
            focusCoils = 0;
            var result = super.validate(protocol, chunks);
            // Mekanism records every non-air inner cell, including harmless snow, as a component.
            if (result.isFormed()) {
                protocol.internalLocations.removeIf(pos -> world.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.SNOW));
            }
            return result;
        }
        for (var cell : lunar.cells()) {
            var state = mekanism.common.util.WorldUtils.getBlockState(world, chunks, cell.pos()).orElse(null);
            if (state == null || !lunar.matches(cell, state)) return FormationResult.FAIL;
            if (cell.role() == StructurePart.CORE) {
                protocol.internalLocations.add(cell.pos());
            } else {
                var result = validateFrame(protocol, cell.pos(), state, getCasingType(state), false);
                if (!result.isFormed()) return result;
            }
        }
        for (var offset : LunarArray.clearance()) {
            var state = mekanism.common.util.WorldUtils.getBlockState(world, chunks, lunar.base().offset(offset));
            if (state.isEmpty() || !isClear(state.get())) return FormationResult.FAIL;
        }
        return FormationResult.SUCCESS;
    }
    @Override
    protected net.minecraft.core.Direction getSide(BlockPos pos) {
        if (corona != null) return corona.side(pos);
        return lunar == null ? super.getSide(pos) : lunar.front();
    }
    public ArmoryStructureValidator(MegastructureKind kind) {
        super(new VoxelCuboid(Math.min(kind.sizeX, kind.sizeZ), kind.sizeY, Math.min(kind.sizeX, kind.sizeZ)),
              new VoxelCuboid(Math.max(kind.sizeX, kind.sizeZ), kind.sizeY, Math.max(kind.sizeX, kind.sizeZ)));
        this.kind = kind;
    }
    @Override
    public boolean precheck() {
        // A coil touches the shell. Mekanism can run a scheduled formation on the invalidated
        // graph just before rebuilding it. Only a live graph may claim the shared inventory ID.
        if (kind == MegastructureKind.SYNTHESIS && !structure.isValid()) return false;
        boolean validShape = checkShape();
        // Watch a complete shell even if its interior fails. Forget the bounds when the shell changes.
        if (structure.getController() instanceof ArmoryMultiblockTile root) {
            root.watchInterior(validShape ? new InteriorUpdates.Watch(root, cuboid.getMinPos(), cuboid.getMaxPos(),
                  lunar == null ? null : lunar.base(), corona == null ? null : corona.center()) : null);
        }
        return validShape;
    }

    private boolean checkShape() {
        if (kind == MegastructureKind.CORONA) {
            if (structure.size() != CoronaGenerator.frameSize()) return false;
            corona = findCorona();
            rotated = corona.rotated();
            cuboid = new VoxelCuboid(corona.min(), corona.max());
            return true;
        }
        lunar = kind == MegastructureKind.CONDENSER && structure.size() == LunarArray.frameSize() ? findArray() : null;
        if (lunar != null) {
            cuboid = new VoxelCuboid(lunar.min(), lunar.max());
            return true;
        }
        if (!super.precheck()) return false;
        rotated = cuboid.length() == kind.sizeZ && cuboid.width() == kind.sizeX;
        return cuboid.height() == kind.sizeY && ((cuboid.length() == kind.sizeX && cuboid.width() == kind.sizeZ) || rotated);
    }
    @Override
    protected CasingType getCasingType(BlockState state) {
        if (corona != null && state.is(GeneratorsBlocks.REACTOR_GLASS.get())) return CasingType.OTHER;
        if (!(state.getBlock() instanceof ArmoryStructureBlock block) || block.part.family.kind != kind) return CasingType.INVALID;
        return switch (block.part.role) {
            case SUPPORT, COLLECTION, CONSTRAINT, ARRAY_EMITTER -> lunar == null ? CasingType.INVALID : CasingType.FRAME;
            case INDUCTION_RING, ENERGY_BRIDGE, FOCUSING_POLE -> corona == null ? CasingType.INVALID : CasingType.FRAME;
            case CASING -> CasingType.FRAME;
            case PORT -> CasingType.VALVE;
            case GLASS, CONTROLLER -> CasingType.OTHER;
            default -> CasingType.INVALID;
        };
    }
    @Override
    protected boolean validateInner(BlockState state, Long2ObjectMap<ChunkAccess> chunks, BlockPos pos) {
        var relative = pos.subtract(cuboid.getMinPos());
        var expected = kind.internals(rotated).get(relative);
        if (expected == null) {
            if (isClear(state)) return true;
            if (kind != MegastructureKind.SYNTHESIS || !state.is(ArmoryMegastructures.family(kind).get(StructurePart.FOCUS_COIL).block.get())) return false;
            int slot = SynthesisCoils.slot(relative, rotated);
            if (slot < 0) return false;
            focusCoils |= 1L << slot;
            return true;
        }
        return state.is(ArmoryMegastructures.family(kind).get(expected.role()).block.get())
              && (expected.role() == StructurePart.CORE || state.getValue(BlockStateProperties.FACING) == expected.facing());
    }
    @Override
    public FormationResult postcheck(ArmoryMultiblockData data, Long2ObjectMap<ChunkAccess> chunks) {
        // Select exactly one existing casing for Mekanism's master tick and client effects.
        // A legacy terminal keeps its ownership, including the cached inventory.
        if (corona != null) {
            data.shellMaster = corona.base().above().relative(corona.front(), 4);
        } else if (lunar != null) {
            data.shellMaster = lunar.base().relative(lunar.front(), 9);
        } else {
            data.shellMaster = cuboid.getMinPos();
            boolean legacy = false;
            for (var pos : data.locations) {
                if (hasRole(pos, StructurePart.CONTROLLER)) {
                    if (legacy) return FormationResult.fail(net.minecraft.network.chat.Component.translatable("multiblock.mekanismarmory.error.controller"));
                    data.shellMaster = pos;
                    legacy = true;
                }
                if (!legacy && hasRole(pos, StructurePart.CASING) && pos.getY() == cuboid.getMinPos().getY() + 1
                      && (pos.getX() * 2 == cuboid.getMinPos().getX() + cuboid.getMaxPos().getX()
                      || pos.getZ() * 2 == cuboid.getMinPos().getZ() + cuboid.getMaxPos().getZ())) {
                    data.shellMaster = pos;
                }
            }
        }
        data.rotated = rotated;
        data.focusCoils = focusCoils;
        data.lunar = lunar != null;
        return FormationResult.SUCCESS;
    }
}
