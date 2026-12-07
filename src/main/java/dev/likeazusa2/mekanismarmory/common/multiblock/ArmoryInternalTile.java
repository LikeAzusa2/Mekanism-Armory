package dev.likeazusa2.mekanismarmory.common.multiblock;

import mekanism.common.tile.prefab.TileEntityInternalMultiblock;
import mekanism.api.IConfigurable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;

public final class ArmoryInternalTile extends TileEntityInternalMultiblock implements IConfigurable {
    public ArmoryInternalTile(Holder<Block> block, BlockPos pos, BlockState state) { super(block, pos, state); }
    @Override public InteractionResult onRightClick(Player player) { return InteractionResult.PASS; }
    @Override public InteractionResult onSneakRightClick(Player player) { return InteractionResult.PASS; }
}
