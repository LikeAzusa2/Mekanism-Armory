package dev.likeazusa2.mekanismarmory.mixin;

import dev.likeazusa2.mekanismarmory.common.multiblock.InteriorUpdates;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class IndustrialInteriorMixin implements InteriorUpdates.Access {
    @Unique private final InteriorUpdates armory$interiors = new InteriorUpdates();

    @Override public InteriorUpdates armory$interiorUpdates() {
        return armory$interiors;
    }

    // Includes changes without neighbor notifications, such as commands and state-only rotations.
    @Inject(method = "onBlockStateChange", at = @At("TAIL"))
    private void armory$checkInterior(BlockPos pos, BlockState before, BlockState after, CallbackInfo ci) {
        armory$interiors.changed((ServerLevel) (Object) this, pos, before, after);
    }
}
