package dev.likeazusa2.mekanismarmory.common.factory;

import dev.likeazusa2.mekanismarmory.mixin.FactoryTankAccess;
import java.util.List;
import mekanism.api.IContentsListener;
import mekanism.api.chemical.BasicChemicalTank;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.capabilities.holder.chemical.ChemicalTankHelper;
import mekanism.common.capabilities.holder.chemical.IChemicalTankHolder;
import mekanism.common.content.blocktype.FactoryType;
import mekanism.common.tile.factory.TileEntityItemStackChemicalToItemStackFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

public class AlloyChemicalFactory extends TileEntityItemStackChemicalToItemStackFactory {
    // Only old saves can populate this queue. It is never an input or a recipe source.
    private static final String LEGACY = "legacyChemicals";
    private ListTag legacy;

    public AlloyChemicalFactory(Holder<Block> block,BlockPos pos,BlockState state) {
        super(block,pos,state);
        // Mek's constant usage divides the remaining per-operation cost by remaining ticks.
        // Its saved counter, however, includes every operation in a batch.
        var access=(FactoryTankAccess)this;
        var original=access.armory$usage();
        access.armory$usage((used,ticks)->original.getToUse(used/Math.max(1,getOperationsPerTick()),ticks));
    }

    @Override public IChemicalTankHolder getInitialChemicalTanks(IContentsListener listener) {
        var block=(ArmoryFactories.AlloyBlock)getBlockHolder().value();
        long capacity=block.rank.lanes*(block.process==FactoryType.INFUSING?1000L:210L)*FactoryStacking.scale(block.rank);
        var changed=markAllMonitorsChanged(listener);
        var tank=block.process==FactoryType.INFUSING || block.process==FactoryType.COMPRESSING
              ? BasicChemicalTank.createModern(capacity,this::containsRecipeB,changed)
              : BasicChemicalTank.inputModern(capacity,this::containsRecipeB,changed);
        ((FactoryTankAccess)this).armory$tank(tank);
        var builder=ChemicalTankHelper.forSideWithConfig(this);
        builder.addTank(tank);
        return builder.build();
    }

    @Override public void loadAdditional(CompoundTag tag,HolderLookup.Provider provider) {
        var tanks=tag.getList("chemical_tanks",Tag.TAG_COMPOUND);
        if (tanks.size()>1) {
            // Old saves didn't record which medium owned an unfinished operation.
            tag=tag.copy();
            tag.remove("progress");
            tag.remove("used_so_far");
            tag.getCompound("armoryControl").remove("batch");
        }
        super.loadAdditional(tag,provider);
        for (int i=0;i<tanks.size();i++) {
            var row=tanks.getCompound(i);
            if (row.getByte("tank")>0) defer(row.getCompound("stored").copy());
        }
        restoreNext(provider);
    }

    public void migrateItem(List<ChemicalStack> tanks) {
        getChemicalTank().setStackUnchecked(tanks.getFirst().copy());
        for (int i=1;i<tanks.size();i++) {
            var stack=tanks.get(i);
            if (!stack.isEmpty()) defer(stack.save(getLevel().registryAccess()));
        }
        restoreNext(getLevel().registryAccess());
    }

    private void defer(Tag stack) {
        if (legacy==null) legacy=new ListTag();
        legacy.add(stack);
    }

    public void saveLegacy(CompoundTag tag) {
        if (legacy!=null) tag.put(LEGACY,legacy.copy());
    }

    void loadLegacy(CompoundTag tag) {
        var saved=tag.getList(LEGACY,Tag.TAG_COMPOUND);
        legacy=saved.isEmpty()?null:saved.copy();
    }

    private void restoreNext(HolderLookup.Provider provider) {
        if (legacy!=null && getChemicalTank().isEmpty()) {
            getChemicalTank().setStackUnchecked(ChemicalStack.parse(provider,legacy.getFirst()).orElseThrow());
            legacy.remove(0);
            if (legacy.isEmpty()) legacy=null;
        }
    }

    @Override protected void handleSecondaryFuel() {
        if (legacy!=null) restoreNext(getLevel().registryAccess());
        super.handleSecondaryFuel();
    }
}
