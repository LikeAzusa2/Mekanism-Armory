package dev.likeazusa2.mekanismarmory.common.factory;

import mekanism.api.recipes.CombinerRecipe;
import mekanism.api.recipes.cache.CachedRecipe;
import mekanism.common.tile.factory.TileEntityCombiningFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** The shared secondary slot is spent only at completion. Reserve against it before charging new lanes. */
final class AlloyCombiningFactory extends TileEntityCombiningFactory {
    private final int[] reserved;
    private final int[] units;
    private int total;

    AlloyCombiningFactory(Holder<Block> block,BlockPos pos,BlockState state) {
        super(block,pos,state);
        reserved=new int[progress.length];
        units=new int[progress.length];
    }

    void begin(int[] batches) {
        total=0;
        var extra=getExtraSlot().getStack();
        for(int i=0;i<reserved.length;i++) {
            if (progress[i]==0 || inputSlots.get(i).isEmpty()) reserved[i]=0;
            else if (reserved[i]==0 && !extra.isEmpty()) {
                // Reconstruct running commitments after loading a chunk or installing a higher tier.
                var recipe=getRecipe(i);
                if (recipe!=null) reserved[i]=(int)recipe.getExtraInput().getNeededAmount(extra)*Math.max(1,batches[i]);
            }
            total+=reserved[i];
        }
    }

    @Override public CachedRecipe<CombinerRecipe> createNewCachedRecipe(CombinerRecipe recipe,int lane) {
        return super.createNewCachedRecipe(recipe,lane).setPostProcessOperations(tracker->{
            var extra=getExtraSlot().getStack();
            int unit=units[lane]=(int)recipe.getExtraInput().getNeededAmount(extra);
            if (unit>0 && progress[lane]==0) tracker.updateOperations(Math.max(0,extra.getCount()-total)/unit);
        });
    }

    void account(int lane,int batch) {
        total-=reserved[lane];
        reserved[lane]=progress[lane]==0?0:units[lane]*batch;
        total+=reserved[lane];
    }
}
