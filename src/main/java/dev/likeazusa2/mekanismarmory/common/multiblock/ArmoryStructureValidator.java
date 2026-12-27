package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import mekanism.common.lib.math.voxel.VoxelCuboid;
import mekanism.common.lib.multiblock.CuboidStructureValidator;
import mekanism.common.lib.multiblock.FormationProtocol.CasingType;
import mekanism.common.lib.multiblock.FormationProtocol.FormationResult;
import mekanism.generators.common.registries.GeneratorsBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;

public final class ArmoryStructureValidator extends CuboidStructureValidator<ArmoryMultiblockData> {
    private final MegastructureKind kind;
    private boolean rotated;
    private long focusCoils;
    private LunarArray.Plan lunar;
    private CoronaGenerator.Plan corona;

    // Mekanism prefers the master-capable controller. Only the opposite side of the base spans 18 blocks.
    private LunarArray.Plan findArray() {
        if (!(structure.getController() instanceof ArmoryMultiblockTile root) || !root.canBeMaster()) return null;
        for (var front : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos base = root.getBlockPos().relative(front.getOpposite(), 9);
            if (structure.contains(base.relative(front.getOpposite(), 9))) return LunarArray.plan(base, front);
        }
        return null;
    }

    @Override
    public FormationResult validate(mekanism.common.lib.multiblock.FormationProtocol<ArmoryMultiblockData> protocol,
          Long2ObjectMap<ChunkAccess> chunks) {
        if (corona != null) {
            for (var cell : corona.cells()) {
                var state = mekanism.common.util.WorldUtils.getBlockState(world, chunks, cell.pos()).orElse(null);
                if (state == null || !cell.matches(state)) return FormationResult.FAIL;
                var result = validateFrame(protocol, cell.pos(), state, getCasingType(state), false);
                if (!result.isFormed()) return result;
            }
            for (var pos : corona.clearance()) {
                var state = mekanism.common.util.WorldUtils.getBlockState(world, chunks, pos);
                if (state.isEmpty() || !state.get().isAir()) return FormationResult.FAIL;
            }
            return FormationResult.SUCCESS;
        }
        if (lunar == null) {
            focusCoils = 0;
            return super.validate(protocol, chunks);
        }
        for (var cell : lunar.cells()) {
            var state = mekanism.common.util.WorldUtils.getBlockState(world, chunks, cell.pos()).orElse(null);
            if (state == null || !cell.matches(state)) return FormationResult.FAIL;
            if (cell.role() == StructurePart.CORE) {
                protocol.internalLocations.add(cell.pos());
            } else {
                var result = validateFrame(protocol, cell.pos(), state, getCasingType(state), false);
                if (!result.isFormed()) return result;
            }
        }
        for (var offset : LunarArray.clearance()) {
            var state = mekanism.common.util.WorldUtils.getBlockState(world, chunks, lunar.base().offset(offset));
            if (state.isEmpty() || !state.get().isAir()) return FormationResult.FAIL;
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
        if (structure.getController() instanceof ArmoryMultiblockTile root && root.canBeMaster()) {
            root.watchInterior(validShape ? new InteriorUpdates.Watch(root, cuboid.getMinPos(), cuboid.getMaxPos(),
                  lunar == null ? null : lunar.base(), corona == null ? null : corona.center()) : null);
        }
        return validShape;
    }

    private boolean checkShape() {
        if (kind == MegastructureKind.CORONA) {
            if (structure.size() != CoronaGenerator.frameSize()
                  || !(structure.getController() instanceof ArmoryMultiblockTile root) || !root.canBeMaster()) return false;
            var front = root.getBlockState().getValue(BlockStateProperties.FACING);
            if (!front.getAxis().isHorizontal()) return false;
            corona = CoronaGenerator.plan(CoronaGenerator.base(root.getBlockPos(), front), front);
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
            if (state.isAir()) return true;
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
        // The sparse templates already require their single terminal at the designated position.
        if (lunar == null && corona == null) {
            long controllers = data.locations.stream().filter(pos -> world.getBlockState(pos).is(
                  ArmoryMegastructures.family(kind).get(StructurePart.CONTROLLER).block.get())).count();
            if (controllers != 1) return FormationResult.fail(Component.translatable("multiblock.mekanismarmory.error.controller"));
        }
        data.rotated = rotated;
        data.focusCoils = focusCoils;
        data.lunar = lunar != null;
        return FormationResult.SUCCESS;
    }
}
