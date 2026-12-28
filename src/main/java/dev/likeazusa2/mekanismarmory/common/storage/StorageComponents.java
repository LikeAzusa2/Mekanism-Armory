package dev.likeazusa2.mekanismarmory.common.storage;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import java.util.List;
import java.util.Locale;
import mekanism.api.text.EnumColor;
import mekanism.common.MekanismLang;
import mekanism.common.block.attribute.AttributeTier;
import mekanism.common.block.prefab.BlockTile;
import mekanism.common.content.blocktype.BlockTypeTile;
import mekanism.common.item.ItemQIODrive;
import mekanism.common.item.block.ItemBlockInductionCell;
import mekanism.common.item.block.ItemBlockInductionProvider;
import mekanism.common.registration.impl.*;
import mekanism.common.tier.InductionCellTier;
import mekanism.common.tier.InductionProviderTier;
import mekanism.common.tier.QIODriveTier;
import mekanism.common.tile.multiblock.TileEntityInductionCell;
import mekanism.common.tile.multiblock.TileEntityInductionProvider;
import mekanism.common.util.StorageUtils;
import mekanism.common.util.text.EnergyDisplay;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

public final class StorageComponents {
    static final ItemDeferredRegister ITEMS = new ItemDeferredRegister(MekanismArmory.MOD_ID);
    public final BlockRegistryObject<BlockTile<TileEntityInductionCell, BlockTypeTile<TileEntityInductionCell>>, ItemBlockInductionCell> cell;
    public final BlockRegistryObject<BlockTile<TileEntityInductionProvider, BlockTypeTile<TileEntityInductionProvider>>, ItemBlockInductionProvider> provider;
    public final ItemRegistryObject<ItemQIODrive> drive;
    private final TileEntityTypeRegistryObject<TileEntityInductionCell> cellTile;
    private final TileEntityTypeRegistryObject<TileEntityInductionProvider> providerTile;
    private final Rank rank;
    private final int factor;

    StorageComponents(Rank rank, int factor, BlockDeferredRegister blocks, TileEntityTypeDeferredRegister tiles) {
        this.rank = rank;
        this.factor = factor;
        String prefix = rank.name().toLowerCase(Locale.ROOT);
        cell = blocks.register(prefix + "_induction_cell", this::cellBlock, (block, props) -> new CellItem(block, props));
        provider = blocks.register(prefix + "_induction_provider", this::providerBlock, (block, props) -> new ProviderItem(block, props));
        cellTile = tiles.<TileEntityInductionCell>builder(cell, (pos, state) -> new TileEntityInductionCell(cell, pos, state)).build();
        providerTile = tiles.<TileEntityInductionProvider>builder(provider, (pos, state) -> new TileEntityInductionProvider(provider, pos, state)).build();
        drive = ITEMS.registerItem("qio_drive_" + prefix, props -> new DriveItem(props));
    }

    private BlockTile<TileEntityInductionCell, BlockTypeTile<TileEntityInductionCell>> cellBlock() {
        var type = BlockTypeTile.BlockTileBuilder.<TileEntityInductionCell>createBlock(() -> cellTile, MekanismLang.DESCRIPTION_INDUCTION_CELL)
              .withEnergyConfig(this::capacity).with(new AttributeTier<>(InductionCellTier.ULTIMATE)).internalMultiblock().build();
        return new BlockTile<>(type, props -> props.mapColor(InductionCellTier.ULTIMATE.getBaseTier().getMapColor()));
    }

    private BlockTile<TileEntityInductionProvider, BlockTypeTile<TileEntityInductionProvider>> providerBlock() {
        var type = BlockTypeTile.BlockTileBuilder.<TileEntityInductionProvider>createBlock(() -> providerTile, MekanismLang.DESCRIPTION_INDUCTION_PROVIDER)
              .with(new AttributeTier<>(InductionProviderTier.ULTIMATE)).internalMultiblock().build();
        return new BlockTile<>(type, props -> props.mapColor(InductionProviderTier.ULTIMATE.getBaseTier().getMapColor()));
    }

    private long scale(long value) {
        return value > Long.MAX_VALUE / factor ? Long.MAX_VALUE : value * factor;
    }

    public long capacity() { return scale(InductionCellTier.ULTIMATE.getMaxEnergy()); }
    public long output() { return scale(InductionProviderTier.ULTIMATE.getOutput()); }

    public interface MatrixItem {
        StorageComponents matrixTier();
    }

    private final class CellItem extends ItemBlockInductionCell implements MatrixItem {
        CellItem(BlockTile<TileEntityInductionCell, BlockTypeTile<TileEntityInductionCell>> block, Properties props) { super(block, props); }

        @Override public StorageComponents matrixTier() { return StorageComponents.this; }
        @Override public Component getName(ItemStack stack) { return Component.translatable(getDescriptionId(stack)).withColor(rank.color); }

        @Override
        protected void addStats(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(MekanismLang.CAPACITY.translateColored(TextColor.fromRgb(rank.color), EnumColor.GRAY, EnergyDisplay.of(capacity())));
            StorageUtils.addStoredEnergy(stack, tooltip, false);
        }
    }

    private final class ProviderItem extends ItemBlockInductionProvider implements MatrixItem {
        ProviderItem(BlockTile<TileEntityInductionProvider, BlockTypeTile<TileEntityInductionProvider>> block, Properties props) { super(block, props); }

        @Override public StorageComponents matrixTier() { return StorageComponents.this; }
        @Override public Component getName(ItemStack stack) { return Component.translatable(getDescriptionId(stack)).withColor(rank.color); }

        @Override
        protected void addStats(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(MekanismLang.INDUCTION_PORT_OUTPUT_RATE.translateColored(TextColor.fromRgb(rank.color), EnumColor.GRAY, EnergyDisplay.of(output())));
        }
    }

    public final class DriveItem extends ItemQIODrive {
        DriveItem(Properties props) { super(QIODriveTier.SUPERMASSIVE, props); }
        @Override public Component getName(ItemStack stack) { return Component.translatable(getDescriptionId(stack)).withColor(rank.color); }
        @Override public long getCountCapacity(ItemStack stack) { return scale(QIODriveTier.SUPERMASSIVE.getMaxCount()); }

        // Each distinct type persists a UUID and count, so bound metadata growth independently of item volume.
        @Override
        public int getTypeCapacity(ItemStack stack) {
            return QIODriveTier.SUPERMASSIVE.getMaxTypes() + (rank.ordinal() + 1) * 4096;
        }
    }
}
