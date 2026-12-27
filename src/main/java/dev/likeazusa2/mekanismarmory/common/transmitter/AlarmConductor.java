package dev.likeazusa2.mekanismarmory.common.transmitter;

import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineRouting;
import mekanism.common.block.transmitter.BlockSmallTransmitter;
import mekanism.common.content.blocktype.BlockTypeTile;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

final class AlarmConductor<T extends TileEntityTransmitter> extends BlockSmallTransmitter<T> {
    AlarmConductor(BlockTypeTile<T> type) {
        super(type);
    }

    @Override
    protected boolean isSignalSource(BlockState state) { return true; }

    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        return level.getBlockEntity(pos) instanceof TileEntityTransmitter tile && PipelineRouting.alarm(tile) ? 15 : 0;
    }
}
