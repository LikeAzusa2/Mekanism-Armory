package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import mekanism.common.block.transmitter.BlockTransmitter;
import mekanism.common.content.network.transmitter.ThermodynamicConductor;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import mekanism.common.util.MekanismUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDestroyBlockEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

/** Only entry buffers need protection. Ordinary items in transit still drop through Mekanism. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class PipelineGuards {
    private PipelineGuards() {}

    private static boolean buffered(Level level, BlockPos pos) {
        if (level.isClientSide) return false;
        // Explosion lists can be large. Look up the loaded chunk once and skip unrelated block entities.
        var chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        if (chunk == null || !(chunk.getBlockState(pos).getBlock() instanceof BlockTransmitter<?>)
              || !(chunk.getBlockEntity(pos) instanceof TileEntityTransmitter tile)) return false;
        var state = PipeState.find(tile);
        return state != null && !state.pending.isEmpty();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void mine(BlockEvent.BreakEvent event) {
        if (event.getState().getBlock() instanceof BlockTransmitter<?> && event.getLevel() instanceof Level level
              && buffered(level, event.getPos())) {
            event.setCanceled(true);
            event.getPlayer().displayClientMessage(Component.translatable("pipe.mekanismarmory.break"), true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void dismantle(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        if (!player.isShiftKeyDown() || event.getLevel().isClientSide || !MekanismUtils.canUseAsWrench(event.getItemStack())
              || !buffered(event.getLevel(), event.getPos())) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.FAIL);
        player.displayClientMessage(Component.translatable("pipe.mekanismarmory.break"), true);
    }

    @SubscribeEvent
    public static void mobDamage(LivingDestroyBlockEvent event) {
        if (event.getState().getBlock() instanceof BlockTransmitter<?> && buffered(event.getEntity().level(), event.getPos())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void detonate(ExplosionEvent.Detonate event) {
        var level = event.getLevel();
        if (!level.isClientSide) event.getAffectedBlocks().removeIf(pos -> buffered(level, pos));
    }

    // A temperature trip controls the entire conductor, including faces that normally use
    // their original connection type. Editing one behind the controller would bypass the cut.
    public static boolean managed(TileEntityTransmitter tile, PipeState state, Direction face) {
        return state.config.enabled && (state.config.ports[face.ordinal()].mode != 0 || state.tripped
              || state.config.temp > 0 && tile.getTransmitter() instanceof ThermodynamicConductor);
    }
}
