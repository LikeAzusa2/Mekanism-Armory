package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.storage.StorageComponents;
import java.util.HashMap;
import java.util.Map;
import mekanism.common.content.matrix.MatrixEnergyContainer;
import mekanism.common.tile.multiblock.TileEntityInductionCell;
import mekanism.common.tile.multiblock.TileEntityInductionProvider;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MatrixEnergyContainer.class, remap = false)
abstract class StorageMatrixMixin {
    // Only store Armory positions. Mek keeps the base tier for providers after formation.
    @Unique private Map<BlockPos, Long> armory$limits;

    @Inject(method = "addCell", at = @At("RETURN"))
    private void armory$cell(BlockPos pos, TileEntityInductionCell cell, CallbackInfo ci) {
        if (cell.getBlockState().getBlock().asItem() instanceof StorageComponents.MatrixItem) {
            if (armory$limits == null) armory$limits = new HashMap<>();
            armory$limits.put(pos.immutable(), cell.getEnergyContainer().getMaxEnergy());
        }
    }

    // Mek 10.7.19 adds this operand even on removal. Negate it only for our own cells.
    @ModifyExpressionValue(method = "removeInternal", at = @At(value = "INVOKE", target = "Lmekanism/api/energy/IEnergyContainer;getMaxEnergy()J"))
    private long armory$removeCell(long original, BlockPos pos) {
        Long capacity = armory$limits == null ? null : armory$limits.remove(pos);
        return capacity == null ? original : -capacity;
    }

    @ModifyExpressionValue(method = "addProvider", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/InductionProviderTier;getOutput()J"))
    private long armory$provider(long original, BlockPos pos, TileEntityInductionProvider provider) {
        if (provider.getBlockState().getBlock().asItem() instanceof StorageComponents.MatrixItem item) {
            if (armory$limits == null) armory$limits = new HashMap<>();
            long output = item.matrixTier().output();
            armory$limits.put(pos.immutable(), output);
            return output;
        }
        return original;
    }

    @ModifyExpressionValue(method = "removeInternal", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/InductionProviderTier;getOutput()J"))
    private long armory$removeProvider(long original, BlockPos pos) {
        Long rate = armory$limits == null ? null : armory$limits.remove(pos);
        return rate == null ? original : rate;
    }

    @Inject(method = "invalidate", at = @At("RETURN"))
    private void armory$clearRates(CallbackInfo ci) {
        armory$limits = null;
    }
}
