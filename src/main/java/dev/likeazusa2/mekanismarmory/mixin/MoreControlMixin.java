package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.factory.*;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import com.llamalad7.mixinextras.sugar.Local;
import mekanism.api.IContentsListener;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.recipe.lookup.monitor.FactoryRecipeCacheLookupMonitor;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.injection.callback.*;

@Pseudo
@Mixin(targets={"com.jerry.mekaf.common.tile.factory.base.TileEntityAdvancedFactoryBase",
      "com.jerry.mekmm.common.tile.factory.TileEntityMoreMachineFactory"},remap=false)
abstract class MoreControlMixin implements FactoryControl.More {
    @Shadow(remap=false) @Final public int[] progress;
    @Shadow(remap=false) protected FactoryRecipeCacheLookupMonitor<?>[] recipeCacheLookupMonitors;
    @Shadow(remap=false) protected abstract IInventorySlot getExtraSlot();
    @Shadow(remap=false) private boolean sorting;
    @Unique private FactoryControl armory$more;

    @Inject(method="<init>",at=@At("RETURN"))
    private void armory$defaultGrouping(CallbackInfo ci) {
        var spec=FactoryExtension.of(((TileEntityConfigurableMachine)(Object)this).getBlockHolder().value());
        if(spec!=null && spec.groupedInputs())sorting=true;
    }
    @Unique private boolean armory$processing;
    @Unique private IContentsListener armory$notify;

    @Override public IInventorySlot armory$extra() {return getExtraSlot();}
    @Override public void armory$wake() {
        for(var monitor:recipeCacheLookupMonitors)monitor.onChange();
    }
    @Override public FactoryControl armory$control() {
        if (armory$more==null) {
            var tile=(TileEntityConfigurableMachine)(Object)this;
            var spec=FactoryExtension.of(tile.getBlockHolder().value());
            if (spec!=null) armory$more=FactoryControl.create(tile,spec,progress);
        }
        return armory$more;
    }

    @Inject(method="loadAdditional",at=@At("TAIL"))
    private void armory$load(CompoundTag tag,HolderLookup.Provider provider,CallbackInfo ci) {
        if(armory$control()!=null)armory$more.load(tag.getCompound("armoryControl"));
    }
    @Inject(method="saveAdditional",at=@At("TAIL"))
    private void armory$save(CompoundTag tag,HolderLookup.Provider provider,CallbackInfo ci) {
        if(armory$more!=null)tag.put("armoryControl",armory$more.save(true));
    }

    @ModifyReturnValue(method="markAllMonitorsChanged",at=@At("RETURN"))
    private IContentsListener armory$coalesce(IContentsListener original) {
        if(FactoryExtension.of(((TileEntityConfigurableMachine)(Object)this).getBlockHolder().value())==null)return original;
        return ()->{if (armory$processing)armory$notify=original;else original.onContentsChanged();};
    }

    @ModifyReturnValue(method="getOperationsPerTick",at=@At("RETURN"))
    private int armory$batch(int n) {
        return armory$processing?armory$more.operations(n):n;
    }

    @WrapOperation(method="onUpdateServer",at=@At(value="INVOKE",
          target="Lmekanism/common/recipe/lookup/monitor/FactoryRecipeCacheLookupMonitor;updateAndProcess()Z"))
    private boolean armory$lane(FactoryRecipeCacheLookupMonitor<?> monitor,Operation<Boolean> original,@Local(ordinal=0) int lane) {
        if(armory$more==null)return original.call(monitor);
        var ctrl=armory$more;
        if(lane==0) {
            ctrl.begin();
            armory$processing=true;
        }
        boolean active=false;
        if(ctrl.grouping==null || ctrl.grouping.workers(lane)>0) {
            ctrl.select(lane);
            long before=ctrl.power.getEnergy();
            active=!ctrl.waitForPower(before) && original.call(monitor);
            ctrl.paid(before-ctrl.power.getEnergy());
        }
        if(lane==progress.length-1) {
            armory$processing=false;
            if(armory$notify!=null) {
                armory$notify.onContentsChanged();
                armory$notify=null;
            }
        }
        return active;
    }

    @Inject(method="onUpdateServer",at=@At("RETURN"))
    private void armory$radio(CallbackInfoReturnable<Boolean> cir) {
        if(armory$more!=null)armory$more.radio.tick();
    }
}
