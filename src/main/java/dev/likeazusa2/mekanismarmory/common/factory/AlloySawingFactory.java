package dev.likeazusa2.mekanismarmory.common.factory;

import mekanism.api.recipes.SawmillRecipe.ChanceOutput;
import mekanism.api.recipes.cache.CachedRecipe.OperationTracker;
import mekanism.api.recipes.outputs.IOutputHandler;
import mekanism.api.recipes.outputs.OutputHelper;
import mekanism.common.tile.factory.TileEntitySawingFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Keep Mek's capacity checks but emit exactly one secondary roll per operation. */
public final class AlloySawingFactory extends TileEntitySawingFactory {
    AlloySawingFactory(Holder<Block> block,BlockPos pos,BlockState state) {
        super(block,pos,state);
        aggregate(outputHandlers,outputSlots);
    }

    public static void aggregate(IOutputHandler<ChanceOutput>[] outputHandlers,java.util.List<mekanism.api.inventory.IInventorySlot> outputSlots) {
        for (int i=0;i<outputHandlers.length;i++) {
            var check=outputHandlers[i];
            var main=OutputHelper.getOutputHandler(outputSlots.get(2*i),OperationTracker.RecipeError.NOT_ENOUGH_OUTPUT_SPACE);
            var secondary=OutputHelper.getOutputHandler(outputSlots.get(2*i+1),OperationTracker.RecipeError.NOT_ENOUGH_OUTPUT_SPACE);
            outputHandlers[i]=new IOutputHandler<>() {
                @Override public void calculateOperationsCanSupport(OperationTracker tracker,ChanceOutput result) {
                    check.calculateOperationsCanSupport(tracker,result);
                }
                @Override public void handleOutput(ChanceOutput result,int count) {
                    main.handleOutput(result.getMainOutput(),count);
                    var sample=result.getMaxSecondaryOutput();
                    if(!sample.isEmpty()) {
                        int amount=0;
                        for(int j=0;j<count;j++)
                            amount+=(j==0?result.getSecondaryOutput():result.nextSecondaryOutput()).getCount();
                        if(amount>0)secondary.handleOutput(sample.copyWithCount(amount),1);
                    }
                }
            };
        }
    }
}
