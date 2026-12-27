package dev.likeazusa2.mekanismarmory.common.factory;

import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import mekanism.api.MekanismAPITags;
import mekanism.api.security.IBlockSecurityUtils;
import mekanism.common.block.states.BlockStateHelper;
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
        if (player == null || !(level.getBlockEntity(pos) instanceof TileEntityConfigurableMachine source)) return InteractionResult.PASS;
        mekanism.common.registration.impl.BlockRegistryObject<?,?> target;
        if (source instanceof TileEntityFactory<?> nativeFactory) {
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
        var controls=FactoryControl.get(source);
        var settings=controls==null?null:controls.save(true);
        long stored = source.getEnergyContainers(null).getFirst().getEnergy();
        if (!level.setBlockAndUpdate(pos, after)) {
            return InteractionResult.FAIL;
        }
        try {
            if (!(level.getBlockEntity(pos) instanceof TileEntityConfigurableMachine destination) || FactoryControl.get(destination).progress.length != rank.lanes) {
                throw new IllegalStateException("Factory upgrade did not create the requested factory");
            }
            destination.parseUpgradeData(registries, data);
            if (settings!=null) FactoryControl.get(destination).load(settings);
            destination.setCustomName(source.getCustomName());
            // The energy upgrades are read after the native energy copy. Restore the unclamped value.
            FactoryControl.get(destination).power.setEnergy(stored);
            if (FactoryControl.get(destination).power.getEnergy() != stored) {
                throw new IllegalStateException("Insufficient upgraded factory capacity");
            }
            destination.setChanged();
            destination.invalidateCapabilitiesFull();
            destination.sendUpdatePacket();
        } catch (RuntimeException failure) {
            level.setBlockAndUpdate(pos, before);
            if (level.getBlockEntity(pos) instanceof TileEntityConfigurableMachine restored) {
                restored.loadWithComponents(backup, registries);
                restored.setChanged();
                restored.sendUpdatePacket();
            }
            com.mojang.logging.LogUtils.getLogger().error("Failed to upgrade factory at {}", pos, failure);
            return InteractionResult.FAIL;
        }
        context.getItemInHand().consume(1, player);
        return InteractionResult.CONSUME;
    }
}
