package dev.likeazusa2.mekanismarmory.common.factory;

import dev.likeazusa2.mekanismarmory.common.transmitter.routing.FactoryRadio;
import java.util.List;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.tile.factory.TileEntityFactory;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import mekanism.common.capabilities.energy.MachineEnergyContainer;
import java.util.ArrayList;
import mekanism.common.inventory.slot.OutputInventorySlot;
import net.minecraft.nbt.CompoundTag;

/** Per-tile state. Plain Mek factories do not allocate controls or join channels. */
public final class FactoryControl {
    public interface Access {
        FactoryControl armory$control();
        IInventorySlot armory$extra();
        void armory$wake();
    }

    public static FactoryControl get(TileEntityConfigurableMachine tile) {
        return tile instanceof Access a ? a.armory$control() : null;
    }

    public final TileEntityConfigurableMachine tile;
    public final FactoryExtension extension;
    public final MachineEnergyContainer<?> power;
    public final int[] progress;

    public interface More extends Access {
        long getLastUsage();
        int getTicksRequired();
        boolean isSorting();
        void toggleSorting();
    }
    public static FactoryControl create(TileEntityConfigurableMachine tile,FactoryExtension spec,int[] progress) {
        var in=new ArrayList<IInventorySlot>();
        var out=new ArrayList<IInventorySlot>();
        var slots=tile.getInventorySlots(null);
        for(int i=spec.head();i<spec.head()+spec.items()*spec.rank().lanes;i++) {
            var slot=slots.get(i);
            (slot instanceof OutputInventorySlot ? out : in).add(slot);
        }
        return new FactoryControl(tile,in,out,spec,progress);
    }
    public final List<IInventorySlot> inputs, outputs;
    public final ArmoryFactories.Rank rank;
    public final FactoryRadio radio;
    public final FactoryTankGrouping grouping;
    public final int max;
    private final int[] batch;
    private int multiplier=1, lane, share;
    private long groupedUnit;

    public FactoryControl(TileEntityFactory<?> tile,List<IInventorySlot> inputs,List<IInventorySlot> outputs) {
        this(tile,inputs,outputs,null,tile.progress);
    }

    private FactoryControl(TileEntityConfigurableMachine tile,List<IInventorySlot> inputs,List<IInventorySlot> outputs,
          FactoryExtension extension,int[] progress) {
        this.tile=tile;
        this.progress=progress;
        this.extension=extension;
        power=(MachineEnergyContainer<?>)tile.getEnergyContainers(null).getFirst();
        this.inputs=inputs;
        this.outputs=outputs;
        rank=extension==null ? ((ArmoryFactories.AlloyBlock)tile.getBlockHolder().value()).rank : extension.rank();
        max=2<<rank.ordinal();
        batch=new int[rank.lanes];
        inputs.forEach(slot->FactoryStacking.expand(slot,rank));
        outputs.forEach(slot->FactoryStacking.expand(slot,rank));
        if(tile instanceof AlloyCombiningFactory) FactoryStacking.expand(((Access)tile).armory$extra(),rank);
        if(extension!=null)for(var slot:tile.getInventorySlots(null))
            if(slot instanceof mekanism.common.inventory.slot.InputInventorySlot)FactoryStacking.expand(slot,rank);
        grouping=extension!=null && extension.groupedInputs()?new FactoryTankGrouping(this):null;
        radio=new FactoryRadio(this);
    }

    public int multiplier() { return multiplier; }

    public void setMultiplier(int value) {
        if (value<=0 || value>max || Integer.bitCount(value)!=1) return;
        multiplier=value;
        ((Access)tile).armory$wake();
        tile.setChanged();
    }

    public int effective() { return multiplier << FactoryStacking.count(tile); }
    public int displayLimit() {
        if (extension==null || !extension.instant())return effective();
        int speed=Math.clamp(tile.getComponent().getUpgrades(mekanism.api.Upgrade.SPEED),0,8);
        return Math.min(4096,effective()<<speed);
    }
    public int rate() { return Math.min(64 << FactoryStacking.count(tile),FactoryStacking.capacity(rank)); }

    public void begin() {
        if(grouping!=null) {
            grouping.prepare(batch);
            // These three processes have a single machine-wide unit cost. Other processes
            // (notably pressurised reactions) may change it while selecting a recipe.
            groupedUnit=power.getEnergyPerTick();
            share=effective();
            return;
        }
        int multiplier=effective();
        if (tile instanceof AlloyCombiningFactory combining) combining.begin(batch);
        if (multiplier==1 && (extension==null || !extension.instant())) {share=1;return;}
        int active=0;
        for (var input:inputs) if (!input.isEmpty()) active++;
        long unit=power.getEnergyPerTick();
        long available=power.getEnergy();
        share=active==0 || unit<=0 ? multiplier : (int)Math.clamp(available/unit/active,1L,multiplier);
    }

    public void select(int index) {
        lane=index;
        if (progress[lane]==0) batch[lane]=0;
    }

    public int operations(int base) {
        if(progress[lane]>0)return Math.max(1,batch[lane]);
        int parallel=grouping==null?1:grouping.workers(lane);
        return (int)Math.min(4096L,(long)base*share)*parallel;
    }

    // A brownout must not silently turn partially paid batches into smaller ones.
    public boolean waitForPower(long available) {
        if (batch[lane]<2) return false;
        long unit=grouping==null?power.getEnergyPerTick():groupedUnit;
        return unit>0 && available/unit<batch[lane] && power.getMaxEnergy()/unit>=batch[lane];
    }

    public void paid(long cost) {
        if (progress[lane]<=0) {
            batch[lane]=0;
            if (tile instanceof AlloyCombiningFactory combining) combining.account(lane,0);
            return;
        }
        long unit=grouping==null?power.getEnergyPerTick():groupedUnit;
        if (cost>0 && unit>0) {
            batch[lane]=(int)(cost/unit);
            if (tile instanceof AlloyCombiningFactory combining) combining.account(lane,batch[lane]);
        }
    }

    public CompoundTag save(boolean progress) {
        var tag=new CompoundTag();
        tag.putInt("multiplier",multiplier);
        if (progress) tag.putIntArray("batch",batch);
        radio.write(tag);
        if (progress && tile instanceof AlloyChemicalFactory f) f.saveLegacy(tag);
        return tag;
    }

    public void load(CompoundTag tag) {
        int value=tag.getInt("multiplier");
        multiplier=value>0 && value<=max && Integer.bitCount(value)==1?value:1;
        int[] old=tag.getIntArray("batch");
        int ceiling=grouping==null?4096:4096*rank.lanes;
        for(int i=0;i<batch.length;i++) batch[i]=i<old.length?Math.clamp(old[i],0,ceiling):0;
        if(grouping!=null)grouping.invalidate();
        radio.read(tag);
        if (tile instanceof AlloyChemicalFactory f) f.loadLegacy(tag);
    }
}
