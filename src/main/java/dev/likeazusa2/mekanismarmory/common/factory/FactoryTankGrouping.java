package dev.likeazusa2.mekanismarmory.common.factory;

import java.util.Arrays;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalTank;
import mekanism.common.recipe.MekanismRecipeType;
import net.minecraft.world.item.ItemStack;

/** Reserve physical lanes for paid work first. Only idle capacity may follow a different tank. */
public final class FactoryTankGrouping {
    private final FactoryControl control;
    private final IChemicalTank[] inputs, outputs;
    private final int[] workers, demand;
    private final long[] reserved;
    private boolean enabled, dirty=true;
    private int previousLimit;

    FactoryTankGrouping(FactoryControl control) {
        this.control=control;
        int n=control.rank.lanes;
        var tanks=control.tile.getChemicalTanks(null);
        boolean instant=control.extension.instant();
        inputs=new IChemicalTank[n];
        outputs=instant ? new IChemicalTank[n] : null;
        for(int i=0;i<n;i++) {
            inputs[i]=tanks.get(instant?2*i:i);
            if(instant)outputs[i]=tanks.get(2*i+1);
        }
        reserved=new long[n];
        workers=new int[n];
        demand=new int[n];
    }

    public void invalidate() {dirty=true;}

    public int workers(int lane) {return enabled ? workers[lane] : 1;}

    private static void move(IChemicalTank from, IChemicalTank to, long count) {
        long amount=Math.min(count,Math.min(from.getStored(),to.getNeeded()));
        if(amount<=0 || (!to.isEmpty() && !to.isTypeEqual(from.getStack())))return;
        if(to.isEmpty())to.setStackUnchecked(from.getStack().copyWithAmount(amount));
        else to.growStack(amount,Action.EXECUTE);
        from.shrinkStack(amount,Action.EXECUTE);
    }

    void prepare(int[] batches) {
        if(!((FactoryControl.More)control.tile).isSorting()) {
            enabled=false;
            return;
        }
        int limit=control.displayLimit();
        if(enabled && !dirty && previousLimit==limit)return;
        enabled=true;
        previousLimit=limit;
        dirty=false;
        Arrays.fill(reserved,0);
        Arrays.fill(demand,0);
        Arrays.fill(workers,0);
        int free=inputs.length;
        // An in-flight recipe owns its original input and its paid parallelism until completion.
        for(int i=0;i<inputs.length;i++) {
            if(control.progress[i]>0) {
                workers[i]=Math.max(1,Math.ceilDiv(batches[i],limit));
                free-=workers[i];
            }
        }
        if(free<=0)return;
        if(outputs==null) {
            int planned=0;
            for(int i=0;i<inputs.length;i++) {
                if((planned & (1<<i))!=0 || inputs[i].isEmpty())continue;
                planned|=planCrystals(inputs[i].getStack(),limit,batches);
            }
        } else {
            for(int i=0;i<inputs.length;i++) {
                if(workers[i]==0 && !inputs[i].isEmpty())planChemical(i,inputs[i].getStack());
            }
        }
        if(outputs!=null) {
            for(int i=0;i<inputs.length;i++) {
                if(demand[i]<=0)continue;
                long amount=inputs[i].getStored();
                if(control.extension.process().equals("centrifuging")) {
                    var sample=inputs[i].getStack();
                    var recipe=MekanismRecipeType.CENTRIFUGING.getInputCache().findTypeBasedRecipe(control.tile.getLevel(),sample);
                    if(recipe!=null)amount/=Math.max(1,recipe.getInput().getNeededAmount(sample));
                }
                demand[i]=(int)Math.min(inputs.length,Math.ceilDiv(amount,limit));
            }
        }
        // Short jobs release unused capacity to other groups. No per-operation loop.
        while(free>0) {
            int active=0;
            for(int i=0;i<workers.length;i++)if(demand[i]>workers[i])active++;
            if(active==0)break;
            int share=Math.max(1,free/active);
            for(int i=0;i<workers.length && free>0;i++) {
                int grant=Math.min(Math.min(share,free),demand[i]-workers[i]);
                if(grant>0) {
                    workers[i]+=grant;
                    free-=grant;
                }
            }
        }
    }

    /** Combine matching outputs only. Never seed an empty tank bound to a different input. */
    public static void compactProducts(FactoryControl control) {
        var tanks=control.tile.getChemicalTanks(null);
        for(int i=1;i<control.rank.lanes;i++) {
            var source=tanks.get(i);
            if(source.isEmpty())continue;
            for(int j=0;j<i && !source.isEmpty();j++) {
                var dest=tanks.get(j);
                if(dest.getNeeded()>0 && dest.isTypeEqual(source.getStack()))move(source,dest,source.getStored());
            }
        }
    }

    private void planChemical(int i,ChemicalStack stack) {
        // A full or incompatible output must not trap the matching input.
        int target=-1;
        for(int j=0;j<inputs.length;j++) {
            if(workers[j]!=0 || !inputs[j].isTypeEqual(stack) || outputs[j].getNeeded()==0)continue;
            if(!outputs[j].isEmpty() && !inputs[j].isValid(stack))continue;
            target=j;
            break;
        }
        if(target<0) {
            for(int j=0;j<inputs.length;j++) {
                if(workers[j]==0 && inputs[j].isEmpty() && outputs[j].isEmpty()) {
                    target=j;
                    break;
                }
            }
        }
        if(target<0)return;
        if(target!=i)move(inputs[i],inputs[target],inputs[i].getStored());
        if(!inputs[target].isEmpty())demand[target]=inputs.length;
        if(!inputs[i].isEmpty() && outputs[i].getNeeded()>0)demand[i]=inputs.length;
    }

    private int planCrystals(ChemicalStack stack,int limit,int[] batches) {
        var recipe=MekanismRecipeType.CRYSTALLIZING.getInputCache().findTypeBasedRecipe(control.tile.getLevel(),stack);
        if(recipe==null)return 0;
        long unit=recipe.getInput().getNeededAmount(stack);
        var product=recipe.getOutput(stack);
        if(unit<=0 || product.isEmpty())return 0;
        // Compact into compatible output lanes first. A second slot opens only for overflow.
        var type=stack.copy();
        long remaining=0;
        int mask=0;
        for(int j=0;j<inputs.length;j++) {
            if(!inputs[j].isTypeEqual(type))continue;
            mask|=1<<j;
            long stored=inputs[j].getStored();
            // Wireless delivery prefers occupied tanks. Protect only the paid recipe inputs,
            // otherwise a single running lane can hoard the entire next round.
            if(workers[j]>0) {
                int paid=Math.max(1,batches[j]);
                reserved[j]=unit>stored/paid?stored:unit*paid;
            }
            remaining+=stored-reserved[j];
        }
        for(int j=0;j<inputs.length && remaining>0;j++) {
            if(workers[j]!=0 || (!inputs[j].isEmpty() && !inputs[j].isTypeEqual(type)))continue;
            var out=control.outputs.get(j);
            if(!out.isEmpty() && !ItemStack.isSameItemSameComponents(product,out.getStack()))continue;
            int room=(out.getLimit(product)-out.getCount())/product.getCount();
            if(room<=0)continue;
            long capacity=Math.min(room,inputs[j].getCapacity()/unit);
            if(capacity==0)continue;
            long want=Math.min(remaining,capacity*unit);
            for(int k=0;k<inputs.length && inputs[j].getStored()<want;k++) {
                if(j==k || inputs[k].getStored()<=reserved[k] || !inputs[k].isTypeEqual(type))continue;
                move(inputs[k],inputs[j],Math.min(want-inputs[j].getStored(),inputs[k].getStored()-reserved[k]));
            }
            // Mark even a partial lane as reserved so another input cannot steal its residue.
            mask|=1<<j;
            reserved[j]=want;
            long operations=want/unit;
            demand[j]=operations==0 ? -1 : (int)Math.ceilDiv(operations,limit);
            remaining-=want;
        }
        return mask;
    }
}
