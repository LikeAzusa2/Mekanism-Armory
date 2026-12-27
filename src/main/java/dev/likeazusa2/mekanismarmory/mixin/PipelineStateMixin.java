package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipeState;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineGuards;
import dev.likeazusa2.mekanismarmory.common.transmitter.routing.PipelineRouting;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TileEntityTransmitter.class, remap = false)
abstract class PipelineStateMixin implements PipeState.Access {
    @Unique private PipeState armory$state;

    public PipeState armory$routing() { return armory$state; }
    public void armory$routing(PipeState state) { armory$state = state; }

    // Use Mek's resolved arm, not the normal of the hit box. Keep its center-click dye action.
    @Inject(method = "onSneakRightClick", cancellable = true, at = @At(value = "INVOKE",
          target = "Lmekanism/common/content/network/transmitter/Transmitter;setConnectionTypeRaw(Lnet/minecraft/core/Direction;Lmekanism/common/lib/transmitter/ConnectionType;)V"))
    private void armory$protectFace(Player player, Direction side, CallbackInfoReturnable<InteractionResult> ci,
          @Local(ordinal = 1) Direction hitSide) {
        if (armory$state != null && PipelineGuards.managed((TileEntityTransmitter)(Object)this, armory$state, hitSide)) {
            player.displayClientMessage(Component.translatable("pipe.mekanismarmory.managed"), true);
            ci.setReturnValue(InteractionResult.SUCCESS);
        }
    }

    @Inject(method = "saveAdditional", at = @At("TAIL"))
    private void armory$save(CompoundTag tag, HolderLookup.Provider lookup, CallbackInfo ci) {
        if (armory$state != null) tag.put("mekanismarmory:routing", armory$state.save(lookup));
    }

    @Inject(method = "loadAdditional", at = @At("TAIL"))
    private void armory$load(CompoundTag tag, HolderLookup.Provider lookup, CallbackInfo ci) {
        if (armory$state != null) {
            PipelineRouting.leave((TileEntityTransmitter)(Object)this);
            armory$state = null;
        }
        if (tag.contains("mekanismarmory:routing") && PipelineRouting.kind((TileEntityTransmitter)(Object)this) != null)
            armory$state = PipeState.load(lookup,tag.getCompound("mekanismarmory:routing"));
    }

    @Inject(method = "getReducedUpdateTag", at = @At("RETURN"))
    private void armory$display(HolderLookup.Provider lookup, CallbackInfoReturnable<CompoundTag> ci) {
        if (armory$state != null) PipelineRouting.display((TileEntityTransmitter)(Object)this,armory$state,ci.getReturnValue());
    }

    @Inject(method = "onWorldSeparate", at = @At("HEAD"))
    private void armory$leave(boolean present, CallbackInfo ci) {
        if (armory$state != null) PipelineRouting.separate((TileEntityTransmitter)(Object)this,present);
    }

    @Inject(method = "onNeighborBlockChange", at = @At("TAIL"))
    private void armory$neighbor(Direction face, CallbackInfo ci) {
        if (armory$state != null) PipelineRouting.changed((TileEntityTransmitter)(Object)this,face);
    }
}
