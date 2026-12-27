package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import java.util.List;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.chemical.IChemicalTank;

/** Only expose input tanks. Mek's handler fills matching tanks before choosing an empty one. */
record FactoryChemicalInput(List<IChemicalTank> tanks) implements IChemicalHandler {
    public int getChemicalTanks() {return tanks.size();}
    public ChemicalStack getChemicalInTank(int index) {return tanks.get(index).getStack();}
    public long getChemicalTankCapacity(int index) {return tanks.get(index).getCapacity();}
    public boolean isValid(int index,ChemicalStack stack) {return tanks.get(index).isValid(stack);}
    public void setChemicalInTank(int index,ChemicalStack stack) {throw new UnsupportedOperationException("Input only");}
    public ChemicalStack extractChemical(int index,long amount,Action action) {return ChemicalStack.EMPTY;}
    @Override
    public ChemicalStack insertChemical(ChemicalStack stack,Action action) {
        // Preserve Mek's matching-first order without collecting temporary slot lists.
        // Do not call the recipe validator on full tanks in a blocked channel.
        ChemicalStack left=stack;
        int firstEmpty=-1;
        for(int i=0;i<tanks.size();i++) {
            var tank=tanks.get(i);
            if(tank.isEmpty()) {
                if(firstEmpty<0)firstEmpty=i;
            } else if(tank.getNeeded()>0 && tank.isTypeEqual(left)) {
                left=insertChemical(i,left,action);
                if(left.isEmpty())return left;
            }
        }
        if(firstEmpty>=0)for(int i=firstEmpty;i<tanks.size();i++) {
            if(!tanks.get(i).isEmpty())continue;
            left=insertChemical(i,left,action);
            if(left.isEmpty())break;
        }
        return left;
    }
    public ChemicalStack insertChemical(int index,ChemicalStack stack,Action action) {
        return tanks.get(index).insert(stack,action,AutomationType.EXTERNAL);
    }
}
