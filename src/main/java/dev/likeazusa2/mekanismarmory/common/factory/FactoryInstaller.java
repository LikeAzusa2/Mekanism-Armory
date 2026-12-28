package dev.likeazusa2.mekanismarmory.common.factory;

import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks;
import dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage;
import mekanism.common.tile.TileEntityEnergyCube;
import mekanism.common.tile.TileEntityBin;
import mekanism.api.MekanismAPITags;
import mekanism.api.security.IBlockSecurityUtils;
import mekanism.common.block.states.BlockStateHelper;
import mekanism.common.tile.TileEntityChemicalTank;
import mekanism.common.tile.TileEntityFluidTank;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.factory.TileEntityFactory;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.upgrade.IUpgradeData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

public final class FactoryInstaller extends Item {
    private final Rank rank;

    FactoryInstaller(Rank rank, Properties properties) {
        super(properties);
        this.rank = rank;
    }

    @Override
    public Component getName(ItemStack stack) {
        return super.getName(stack).copy().withColor(rank.color);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        return useOn(context);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        if (player == null || !(level.getBlockEntity(pos) instanceof TileEntityMekanism source)) return InteractionResult.PASS;
        mekanism.common.registration.impl.BlockRegistryObject<?,?> target;
        boolean tank = source instanceof TileEntityFluidTank || source instanceof TileEntityChemicalTank;
        boolean storage = tank || source instanceof TileEntityEnergyCube || source instanceof TileEntityBin;
        if (storage) {
            Block block = source.getBlockState().getBlock();
            target = tank ? ArmoryTanks.get(rank).upgrade(block) : ArmoryStorage.get(rank).upgrade(block);
            if (target == null) return InteractionResult.PASS;
        } else if (source instanceof TileEntityFactory<?> nativeFactory) {
            if (!source.getBlockState().is(rank.previous(nativeFactory.getFactoryType())))return InteractionResult.PASS;
            target=rank.machines.get(nativeFactory.getFactoryType()).block;
        } else if(source instanceof FactoryControl.More) {
            target=null;
            for(var entry:FactoryExtension.BLOCKS.entrySet()) {
                var type=entry.getKey();
                if(type.rank()==rank && source.getBlockState().is(type.previous())) {
                    target=entry.getValue();
                    break;
                }
            }
            if(target==null)return InteractionResult.PASS;
        } else return InteractionResult.PASS;
        boolean activeStorage = (source instanceof TileEntityBin || source instanceof TileEntityFluidTank) && source.getActive();
        BlockState before = source.getBlockState();
        if (before.is(MekanismAPITags.Blocks.BLACKLIST_INSTALLER_UPGRADEABLE)
              || !IBlockSecurityUtils.INSTANCE.canAccessOrDisplayError(player, level, pos)
              || !source.playersUsing.isEmpty()) {
            return InteractionResult.FAIL;
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        var registries = level.registryAccess();
        BlockState after = BlockStateHelper.copyStateData(before, target);
        IUpgradeData data = source.getUpgradeData(registries);
        if (data == null) {
            return InteractionResult.FAIL;
        }
        CompoundTag backup = source.saveWithoutMetadata(registries);
        var controls = storage ? null : FactoryControl.get((TileEntityConfigurableMachine) source);
        var settings=controls==null?null:controls.save(true);
        long stored = storage ? storageAmount(source) : source.getEnergyContainers(null).getFirst().getEnergy();
        if (!level.setBlockAndUpdate(pos, after)) {
            return InteractionResult.FAIL;
        }
        try {
            if (!(level.getBlockEntity(pos) instanceof TileEntityMekanism destination) || !destination.getBlockState().is(target.value())) {
                throw new IllegalStateException("Installation did not create the requested block");
            }
            destination.parseUpgradeData(registries, data);
            destination.setCustomName(source.getCustomName());
            // Blockstate alone does not restore the server-side auto-eject flag.
            if (activeStorage) destination.setActive(true);
            if (storage) {
                if (storageAmount(destination) != stored) throw new IllegalStateException("Storage contents changed during upgrade");
            } else {
                var upgraded = FactoryControl.get((TileEntityConfigurableMachine) destination);
                if (upgraded.progress.length != rank.lanes) throw new IllegalStateException("Wrong factory tier");
                if (settings != null) upgraded.load(settings);
                // Energy upgrades are read after the native energy copy. Restore the unclamped value.
                upgraded.power.setEnergy(stored);
                if (upgraded.power.getEnergy() != stored) throw new IllegalStateException("Insufficient upgraded factory capacity");
            }
            destination.setChanged();
            destination.invalidateCapabilitiesFull();
            destination.sendUpdatePacket();
        } catch (RuntimeException failure) {
            level.setBlockAndUpdate(pos, before);
            if (level.getBlockEntity(pos) instanceof TileEntityMekanism restored) {
                restored.loadWithComponents(backup, registries);
                restored.setChanged();
                restored.sendUpdatePacket();
            }
            com.mojang.logging.LogUtils.getLogger().error("Failed to upgrade block at {}", pos, failure);
            return InteractionResult.FAIL;
        }
        if (!player.isCreative()) context.getItemInHand().shrink(1);
        if (player instanceof net.minecraft.server.level.ServerPlayer server) dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.upgraded(server, storage);
        return InteractionResult.CONSUME;
    }

    private static long storageAmount(TileEntityMekanism tile) {
        if (tile instanceof TileEntityEnergyCube cube) return cube.getEnergyContainer().getEnergy();
        if (tile instanceof TileEntityBin bin) return bin.getBinSlot().getCount();
        if (tile instanceof TileEntityFluidTank fluid) return fluid.fluidTank.getFluidAmount();
        return ((TileEntityChemicalTank) tile).getChemicalTank().getStored();
    }
}
