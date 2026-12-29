package dev.likeazusa2.mekanismarmory.common.transmitter;

import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipeState;
import java.util.Comparator;
import java.util.PriorityQueue;
import mekanism.api.security.IBlockSecurityUtils;
import mekanism.common.advancements.MekanismCriteriaTriggers;
import mekanism.common.block.states.BlockStateHelper;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.network.transmitter.*;
import mekanism.common.lib.transmitter.DynamicBufferedNetwork;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import mekanism.common.upgrade.transmitter.TransmitterUpgradeData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

public final class PipelineAlloy extends Item {
    public static final int BATCH = 8;
    private final PipelineTier tier;

    public PipelineAlloy(Properties properties, PipelineTier tier) {
        super(properties);
        this.tier = tier;
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        return useOn(context);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos origin = context.getClickedPos();
        Player player = context.getPlayer();
        if (player == null || !MekanismConfig.general.transmitterAlloyUpgrade.get()
              || !(level.getBlockEntity(origin) instanceof TileEntityTransmitter tile)) return InteractionResult.PASS;
        for (Kind kind : Kind.values()) {
            if (tile.getBlockState().is(kind.previous(tier))) {
                if (level.isClientSide) return InteractionResult.SUCCESS;
                if (!allowed(player, context, origin)) return InteractionResult.FAIL;
                return upgrade(player, context, kind, tile.getTransmitter());
            }
        }
        return InteractionResult.PASS;
    }

    private static boolean allowed(Player player, UseOnContext context, BlockPos pos) {
        Level level = context.getLevel();
        return level.hasChunkAt(pos) && level.mayInteract(player, pos)
              && player.mayUseItemAt(pos, context.getClickedFace(), context.getItemInHand())
              && IBlockSecurityUtils.INSTANCE.canAccess(player, level, pos);
    }

    private InteractionResult upgrade(Player player, UseOnContext context, Kind kind, Transmitter<?, ?, ?> source) {
        var network = source.getTransmitterNetwork();
        if (network == null || !fits(source, kind)) return InteractionResult.FAIL;
        var before = source.getTransmitterTile().getBlockState().getBlock();
        var origin = source.getBlockPos();
        Comparator<Transmitter<?, ?, ?>> closest = Comparator
              .<Transmitter<?, ?, ?>>comparingDouble(t -> t.getBlockPos().distSqr(origin))
              .thenComparing(Transmitter::getBlockPos);
        var batch = new PriorityQueue<>(BATCH, closest.reversed());
        for (var candidate : network.getTransmitters()) {
            if (!candidate.isValid() || candidate.getTransmitterNetwork() != network
                  || !candidate.getTransmitterTile().getBlockState().is(before)
                  || batch.size() == BATCH && closest.compare(candidate, batch.element()) >= 0
                  || !allowed(player, context, candidate.getBlockPos())) continue;
            if (batch.size() == BATCH) batch.remove();
            batch.add(candidate);
        }
        if (batch.isEmpty()) return InteractionResult.FAIL;
        var ordered = batch.stream().sorted(closest).toList();
        saveShares(source);
        Level level = context.getLevel();
        int upgraded = 0;
        for (var segment : ordered) {
            BlockPos pos = segment.getBlockPos();
            if (!segment.isValid() || segment.getTransmitterNetwork() != network || !level.hasChunkAt(pos)
                  || level.getBlockEntity(pos) != segment.getTransmitterTile()
                  || !(segment instanceof IUpgradeableTransmitter<?> from)) continue;
            var state = segment.getTransmitterTile().getBlockState();
            var next = BlockStateHelper.copyStateData(state, kind.holder(tier));
            var routing = PipeState.find(segment.getTransmitterTile());
            segment.startUpgrading();
            var data = from.getUpgradeData();
            if (level.setBlockAndUpdate(pos, next) && restore(level, pos, data, routing)) {
                upgraded++;
            } else {
                level.setBlockAndUpdate(pos, state);
                restore(level, pos, data, routing);
                break;
            }
        }
        network.invalidate(null);
        if (upgraded == 0) return InteractionResult.FAIL;
        if (player instanceof ServerPlayer server) {
            dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(server, "ch3_tier_alloys");
            dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(server, "ch3_pipes");
        }
        if (!player.isCreative()) context.getItemInHand().shrink(1);
        if (player instanceof ServerPlayer serverPlayer) MekanismCriteriaTriggers.ALLOY_UPGRADE.value().trigger(serverPlayer);
        return InteractionResult.CONSUME;
    }

    private boolean fits(Transmitter<?, ?, ?> source, Kind kind) {
        if (!(source instanceof BufferedTransmitter<?, ?, ?, ?> buffered)) return true;
        long capacity = switch (kind) {
            case UNIVERSAL_CABLE -> tier.energy.get();
            case MECHANICAL_PIPE -> tier.fluid.get();
            case PRESSURIZED_TUBE -> tier.chemical.get();
            default -> throw new IllegalStateException("Unexpected buffered transmitter " + kind);
        };
        return capacity >= buffered.getCapacity();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void saveShares(Transmitter<?, ?, ?> source) {
        if (source instanceof BufferedTransmitter buffer && source.getTransmitterNetwork() instanceof DynamicBufferedNetwork network) {
            network.validateSaveShares(buffer);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean restore(Level level, BlockPos pos, TransmitterUpgradeData data, PipeState routing) {
        if (level.getBlockEntity(pos) instanceof TileEntityTransmitter tile
              && tile.getTransmitter() instanceof IUpgradeableTransmitter target && target.dataTypeMatches(data)) {
            target.parseUpgradeData(data);
            PipeState.attach(tile, routing);
            tile.setChanged();
            tile.sendUpdatePacket();
            return true;
        }
        return false;
    }
}
