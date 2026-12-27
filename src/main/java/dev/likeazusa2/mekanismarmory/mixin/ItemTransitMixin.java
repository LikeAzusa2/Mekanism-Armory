package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.ItemTransit;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import mekanism.common.content.network.transmitter.LogisticalTransporterBase;
import mekanism.common.content.transporter.TransporterStack;
import mekanism.common.lib.transmitter.ConnectionType;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LogisticalTransporterBase.class, remap = false)
abstract class ItemTransitMixin {
    @Shadow @Final protected Int2ObjectMap<TransporterStack> needsSync;

    // Skip Mek's unrestricted recalculation and idle wandering for strict deliveries only.
    @Inject(method = "recalculate", at = @At("HEAD"), cancellable = true)
    private void armory$reroute(int id, TransporterStack moving, long previous, CallbackInfoReturnable<Boolean> cir) {
        var route = ((ItemTransit.Carrier) moving).armory$route();
        if (route != null) {
            if (ItemTransit.reroute((LogisticalTransporterBase) (Object) this, moving, route, previous)) {
                needsSync.put(id, moving);
            }
            cir.setReturnValue(true);
        }
    }

    @ModifyExpressionValue(method = "onUpdateServer", at = @At(value = "INVOKE", ordinal = 0,
          target = "Lmekanism/common/content/network/transmitter/LogisticalTransporterBase;getConnectionType(Lnet/minecraft/core/Direction;)Lmekanism/common/lib/transmitter/ConnectionType;"))
    private ConnectionType armory$checkArrival(ConnectionType original, @Local TransporterStack moving) {
        return ((ItemTransit.Carrier) moving).armory$route() == null ? original : ConnectionType.PUSH;
    }

    @ModifyExpressionValue(method = "onUpdateServer", at = @At(value = "INVOKE",
          target = "Lmekanism/common/content/network/InventoryNetwork;getCachedAcceptor(JLnet/minecraft/core/Direction;)Ljava/lang/Object;"))
    private Object armory$acceptor(Object original, @Local TransporterStack moving) {
        var route = ((ItemTransit.Carrier) moving).armory$route();
        return route == null ? original : ItemTransit.delivery((LogisticalTransporterBase) (Object) this, moving, route);
    }

    // Mek's upgrade transfers the exact same stack objects to the new tile. Keep their reservations.
    @WrapWithCondition(method = "remove", at = @At(value = "INVOKE",
          target = "Lmekanism/common/content/transporter/TransporterManager;remove(Lnet/minecraft/world/level/Level;Lmekanism/common/content/transporter/TransporterStack;)V"))
    private boolean armory$removeReservation(Level level, TransporterStack moving) {
        return ((ItemTransit.Carrier) moving).armory$route() == null || !((LogisticalTransporterBase) (Object) this).isUpgrading();
    }
}
