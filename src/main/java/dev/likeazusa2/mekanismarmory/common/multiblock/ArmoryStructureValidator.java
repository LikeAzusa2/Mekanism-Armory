package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import mekanism.common.lib.math.voxel.VoxelCuboid;
import mekanism.common.lib.multiblock.CuboidStructureValidator;
import mekanism.common.lib.multiblock.FormationProtocol.CasingType;
import mekanism.common.lib.multiblock.FormationProtocol.FormationResult;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;

public final class ArmoryStructureValidator extends CuboidStructureValidator<ArmoryMultiblockData> {
    private final MegastructureKind kind;
    private boolean rotated;
    public ArmoryStructureValidator(MegastructureKind kind) {
        super(new VoxelCuboid(Math.min(kind.sizeX, kind.sizeZ), kind.sizeY, Math.min(kind.sizeX, kind.sizeZ)),
              new VoxelCuboid(Math.max(kind.sizeX, kind.sizeZ), kind.sizeY, Math.max(kind.sizeX, kind.sizeZ)));
        this.kind = kind;
    }
    @Override
    public boolean precheck() {
        if (!super.precheck()) return false;
        rotated = cuboid.length() == kind.sizeZ && cuboid.width() == kind.sizeX;
        return cuboid.height() == kind.sizeY && ((cuboid.length() == kind.sizeX && cuboid.width() == kind.sizeZ) || rotated);
    }
    @Override
    protected CasingType getCasingType(BlockState state) {
        if (!(state.getBlock() instanceof ArmoryStructureBlock block) || block.part.family.kind != kind) return CasingType.INVALID;
        return switch (block.part.role) {
            case CASING -> CasingType.FRAME;
            case PORT -> CasingType.VALVE;
            case GLASS, CONTROLLER -> CasingType.OTHER;
            default -> CasingType.INVALID;
        };
    }
    @Override
    protected boolean validateInner(BlockState state, Long2ObjectMap<ChunkAccess> chunks, BlockPos pos) {
        var expected = kind.internals(rotated).get(pos.subtract(cuboid.getMinPos()));
        if (expected == null) return state.isAir();
        return state.is(ArmoryMegastructures.family(kind).get(expected.role()).block.get())
              && (expected.role() == StructurePart.CORE || state.getValue(BlockStateProperties.FACING) == expected.facing());
    }
    @Override
    public FormationResult postcheck(ArmoryMultiblockData data, Long2ObjectMap<ChunkAccess> chunks) {
        long controllers = data.locations.stream().filter(pos -> world.getBlockState(pos).is(
              ArmoryMegastructures.family(kind).get(StructurePart.CONTROLLER).block.get())).count();
        if (controllers != 1) return FormationResult.fail(Component.translatable("multiblock.mekanismarmory.error.controller"));
        data.rotated = rotated;
        return FormationResult.SUCCESS;
    }
}
