package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.factory.*;
import mekanism.common.registries.MekanismDataComponents;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.prefab.TileEntityConfigurableMachine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=TileEntityMekanism.class,remap=false)
abstract class FactoryLifecycleMixin extends BlockEntity {
    FactoryLifecycleMixin(BlockEntityType<?> type,BlockPos pos,BlockState state) {super(type,pos,state);}

    @Inject(method="collectImplicitComponents",at=@At("TAIL"))
    private void armory$pack(DataComponentMap.Builder builder,CallbackInfo ci) {
        if ((Object)this instanceof TileEntityConfigurableMachine tile && FactoryControl.get(tile)!=null) {
            var control=FactoryControl.get(tile);
            var tag=control.save(false);
            if (tile instanceof AlloyChemicalFactory factory) factory.saveLegacy(tag);
            if (tag.size()>1 || control.multiplier()!=1)
                builder.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
        }
    }

    @Inject(method="applyImplicitComponents",at=@At("TAIL"))
    private void armory$unpack(DataComponentInput input,CallbackInfo ci) {
        if ((Object)this instanceof TileEntityConfigurableMachine tile && FactoryControl.get(tile)!=null) {
            var data=input.get(DataComponents.CUSTOM_DATA);
            if (data!=null) FactoryControl.get(tile).load(data.copyTag());
            if (tile instanceof AlloyChemicalFactory factory) {
                var tanks=input.get(MekanismDataComponents.ATTACHED_CHEMICALS);
                if (tanks!=null && tanks.containers().size()>1)
                    factory.migrateItem(tanks.containers());
            }
        }
    }

    @Inject(method="setRemoved",at=@At("HEAD"))
    private void armory$leave(CallbackInfo ci) {
        if ((Object)this instanceof TileEntityConfigurableMachine tile && FactoryControl.get(tile)!=null)
            FactoryControl.get(tile).radio.leave(false);
    }

    @Inject(method="blockRemoved",at=@At("HEAD"))
    private void armory$forget(CallbackInfo ci) {
        if ((Object)this instanceof TileEntityConfigurableMachine tile && FactoryControl.get(tile)!=null)
            FactoryControl.get(tile).radio.leave(true);
    }
}
