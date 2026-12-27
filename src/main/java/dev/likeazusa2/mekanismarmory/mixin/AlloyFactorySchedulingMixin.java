package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.factory.FactoryStacking;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.AlloyBlock;
import mekanism.api.IContentsListener;
import dev.likeazusa2.mekanismarmory.common.factory.FactoryControl;
import java.util.List;
import mekanism.api.inventory.IInventorySlot;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.HolderLookup;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import mekanism.common.CommonWorldTickHandler;
import mekanism.common.recipe.lookup.monitor.FactoryRecipeCacheLookupMonitor;
import mekanism.common.tile.factory.TileEntityFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * A native factory broadcasts each energy debit and each secondary input change to all lanes.
 * Coalesce those broadcasts only inside an Armory processing pass. The tank and energy balance
 * themselves are always live, so a lane can never spend a previous lane's resources twice.
 */
@Mixin(value = TileEntityFactory.class, remap = false)
abstract class AlloyFactorySchedulingMixin implements FactoryControl.Access {
    @ModifyExpressionValue(method="lambda$sortInventory$10",
          at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;getMaxStackSize()I"),require=1)
    private static int armory$sampleLimit(int normal,@com.llamalad7.mixinextras.sugar.Local(argsOnly=true) TileEntityFactory<?> tile) {
        return tile.getBlockHolder().value() instanceof AlloyBlock block
              ? FactoryStacking.limit(normal, FactoryStacking.capacity(block.rank)) : normal;
    }

    @ModifyExpressionValue(method = "distributeItems",
          at=@At(value="INVOKE",target="Lnet/minecraft/world/item/ItemStack;getMaxStackSize()I"),require=1)
    private int armory$sortLimit(int normal) {
        return ((TileEntityFactory<?>)(Object)this).getBlockHolder().value() instanceof AlloyBlock block
              ? FactoryStacking.limit(normal, FactoryStacking.capacity(block.rank)) : normal;
    }

    @Shadow @Final protected List<IInventorySlot> inputSlots;
    @Shadow @Final protected List<IInventorySlot> outputSlots;
    @Shadow protected abstract IInventorySlot getExtraSlot();
    @Unique private FactoryControl armory$controls;

    @Override public IInventorySlot armory$extra() {return getExtraSlot();}
    @Override public void armory$wake() {
        for (var monitor:recipeCacheLookupMonitors) monitor.onChange();
    }
    @Override public FactoryControl armory$control() {
        if (armory$controls==null && armory$isAlloy())
            armory$controls=new FactoryControl((TileEntityFactory<?>)(Object)this,inputSlots,outputSlots);
        return armory$controls;
    }

    @Inject(method="<init>",at=@At("RETURN"))
    private void armory$slots(CallbackInfo ci) {
        if (armory$isAlloy()) armory$control();
    }

    @Inject(method="loadAdditional",at=@At("TAIL"))
    private void armory$load(CompoundTag tag,HolderLookup.Provider provider,CallbackInfo ci) {
        if (armory$isAlloy()) armory$control().load(tag.getCompound("armoryControl"));
    }

    @Inject(method="saveAdditional",at=@At("TAIL"))
    private void armory$save(CompoundTag tag,HolderLookup.Provider provider,CallbackInfo ci) {
        if (armory$isAlloy()) tag.put("armoryControl",armory$control().save(true));
    }

    @ModifyReturnValue(method="getOperationsPerTick",at=@At("RETURN"))
    private int armory$operations(int base) {
        return armory$running ? armory$controls.operations(base) : base;
    }

    @Inject(method="onUpdateServer",at=@At("RETURN"))
    private void armory$radio(CallbackInfoReturnable<Boolean> cir) {
        if (armory$controls!=null) armory$controls.radio.tick();
    }

    @Shadow protected FactoryRecipeCacheLookupMonitor<?>[] recipeCacheLookupMonitors;
    @Shadow @Final private boolean[] activeStates;
    @Unique private int armory$start;
    @Unique private int armory$current;
    @Unique private int armory$lastPaid;
    @Unique private boolean armory$running;
    @Unique private IContentsListener armory$energy;
    @Unique private IContentsListener armory$secondary;

    @Unique
    private boolean armory$isAlloy() {
        return ((TileEntityFactory<?>) (Object) this).getBlockHolder().value() instanceof AlloyBlock;
    }

    @ModifyArg(method = "getInitialEnergyContainers", index = 1, at = @At(value = "INVOKE",
          target = "Lmekanism/common/capabilities/energy/MachineEnergyContainer;input(Lmekanism/common/tile/base/TileEntityMekanism;Lmekanism/api/IContentsListener;)Lmekanism/common/capabilities/energy/MachineEnergyContainer;"))
    private IContentsListener armory$energyChanges(IContentsListener listener) {
        if (!armory$isAlloy()) {
            return listener;
        }
        return () -> {
            if (armory$running) {
                armory$energy = listener;
                armory$lastPaid = armory$current;
            } else {
                listener.onContentsChanged();
            }
        };
    }

    @ModifyReturnValue(method = "markAllMonitorsChanged", at = @At("RETURN"))
    private IContentsListener armory$secondaryChanges(IContentsListener listener) {
        if (!armory$isAlloy()) {
            return listener;
        }
        return () -> {
            if (armory$running) {
                armory$secondary = listener;
            } else {
                listener.onContentsChanged();
            }
        };
    }

    @WrapOperation(method = "onUpdateServer", at = @At(value = "INVOKE",
          target = "Lmekanism/common/recipe/lookup/monitor/FactoryRecipeCacheLookupMonitor;updateAndProcess()Z"))
    private boolean armory$process(FactoryRecipeCacheLookupMonitor<?> original, Operation<Boolean> process,
          @Local(ordinal = 0) int iteration) {
        if (iteration == 0) {
            armory$running = armory$isAlloy();
            if (armory$running) armory$control().begin();
        }
        if (!armory$running) {
            return process.call(original);
        }
        int count = recipeCacheLookupMonitors.length;
        int lane = armory$start + iteration;
        if (lane >= count) {
            lane -= count;
        }
        armory$current = lane;
        var monitor = recipeCacheLookupMonitors[lane];
        var factory=(TileEntityFactory<?>)armory$controls.tile;
        var energy=factory.getEnergyContainer();
        long before=energy.getEnergy();
        armory$controls.select(lane);
        // Input/secondary changes clear hasNoRecipe. Let Mek invalidate all caches on datapack reload.
        if ((!CommonWorldTickHandler.flushTagAndRecipeCaches && monitor.hasNoRecipe(lane) && monitor.getCachedRecipe(lane) == null)
              || armory$controls.waitForPower(before) || !process.call(monitor)) {
            activeStates[lane] = false;
        }
        armory$controls.paid(before-energy.getEnergy());
        if (iteration == count - 1) {
            armory$running = false;
            if (armory$energy != null) {
                armory$energy.onContentsChanged();
                armory$energy = null;
                // Resume after the last paid lane, even if most intermediate slots are empty.
                armory$start = armory$lastPaid + 1 == count ? 0 : armory$lastPaid + 1;
            }
            if (armory$secondary != null) {
                armory$secondary.onContentsChanged();
                armory$secondary = null;
            }
        }
        // We cleared the actual lane above. The original loop would clear the unrotated index.
        return true;
    }
}
