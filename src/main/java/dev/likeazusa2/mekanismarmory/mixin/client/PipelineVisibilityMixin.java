package dev.likeazusa2.mekanismarmory.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.likeazusa2.mekanismarmory.client.machine.PipelineVisuals;
import mekanism.client.render.transmitter.RenderTransmitterBase;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Leave the baked pipe and its connection/tint model untouched. */
@Mixin(value = RenderTransmitterBase.class, remap = false)
abstract class PipelineVisibilityMixin {
    @ModifyReturnValue(method = "shouldRenderTransmitter", at = @At("RETURN"))
    private boolean armory$showContents(boolean original, TileEntityTransmitter tile, Vec3 camera) {
        return original && PipelineVisuals.visible(tile, camera);
    }
}
