package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import mekanism.common.block.prefab.BlockTile;
import mekanism.common.content.blocktype.BlockTypeTile;
import mekanism.common.item.ItemConfigurator;
import mekanism.common.item.ItemConfigurator.ConfiguratorMode;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;

public final class ArmoryStructureBlock extends BlockTile<TileEntityMekanism, BlockTypeTile<TileEntityMekanism>> {
    public final ArmoryMegastructures.Part part;
    public ArmoryStructureBlock(ArmoryMegastructures.Part part) {
        super(part.type, properties -> {
            properties.sound(SoundType.METAL);
            return part.role == StructurePart.GLASS || (part.role.internal && part.role != StructurePart.FOCUS_COIL)
                  || part.role == StructurePart.ARRAY_EMITTER ? properties.noOcclusion() : properties;
        });
        this.part = part;
        // States saved before terminals supported rotation had their display on top.
        if (part.role == StructurePart.CONTROLLER) {
            registerDefaultState(defaultBlockState().setValue(BlockStateProperties.FACING, Direction.UP));
        }
    }
    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moved) {
        super.onPlace(state, level, pos, previous, moved);
        // The array core is internal. Once unformed, its support no longer gets native interior checks.
        if (!level.isClientSide && part.role == StructurePart.CORE && part.family.kind == MegastructureKind.CONDENSER
              && !previous.is(this) && level.getBlockState(pos.below()).is(part.family.get(StructurePart.SUPPORT).block.get())
              && level.getBlockEntity(pos.below()) instanceof ArmoryMultiblockTile support && support.getStructure().isValid()
              && !support.getMultiblock().isFormed()) {
            support.getStructure().markForUpdate(level, false);
        }
        // Orientation can invalidate the template without changing any graph nodes.
        if (!level.isClientSide && previous.is(this) && (part.role == StructurePart.ARRAY_EMITTER
              || part.family.kind == MegastructureKind.CORONA && part.role == StructurePart.CONTROLLER)
              && state.getValue(BlockStateProperties.FACING) != previous.getValue(BlockStateProperties.FACING)
              && level.getBlockEntity(pos) instanceof ArmoryMultiblockTile tile && tile.getStructure().isValid()) {
            tile.getStructure().markForUpdate(level, false);
        }
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
          InteractionHand hand, BlockHitResult hit) {
        if (part.role == StructurePart.CONTROLLER && stack.getItem() instanceof ItemConfigurator configurator
              && configurator.getMode(stack) == ConfiguratorMode.ROTATE) {
            // Let the native item select the clicked face rather than BlockTile's cyclic wrench rotation.
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        // BlockTile opens menus directly, bypassing TileEntityMultiblock.onActivate.
        if (!(level.getBlockEntity(pos) instanceof ArmoryMultiblockTile tile) || !tile.getMultiblock().isFormed()) {
            return InteractionResult.PASS;
        }
        return super.useWithoutItem(state, level, pos, player, hit);
    }
    @Override
    protected boolean skipRendering(BlockState state, BlockState adjacent, Direction direction) {
        return part.role == StructurePart.GLASS && adjacent.getBlock() == this || super.skipRendering(state, adjacent, direction);
    }
}
