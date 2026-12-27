package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.transmitter.routing.GroupPaths;
import mekanism.common.content.network.InventoryNetwork;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=InventoryNetwork.class,remap=false)
abstract class PipelineNetworkMixin {
    @Inject(method={"commit","deregister"},at=@At("HEAD"))
    private void armory$invalidatePaths(CallbackInfo ci) {
        if (!((InventoryNetwork)(Object)this).isRemote()) GroupPaths.invalidate((InventoryNetwork)(Object)this);
    }
}
