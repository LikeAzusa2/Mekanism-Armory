package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks;
import dev.likeazusa2.mekanismarmory.common.tank.RankedChemicalStorage;
import mekanism.api.IContentsListener;
import mekanism.api.chemical.IChemicalTank;
import mekanism.common.capabilities.holder.chemical.ChemicalTankHelper;
import mekanism.common.capabilities.holder.chemical.IChemicalTankHolder;
import mekanism.common.tile.TileEntityChemicalTank;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TileEntityChemicalTank.class, remap = false)
abstract class ArmoryChemicalTankMixin {
    @Shadow private IChemicalTank chemicalTank;

    @Inject(method = "getInitialChemicalTanks", at = @At("HEAD"), cancellable = true)
    private void armory$storage(IContentsListener listener, CallbackInfoReturnable<IChemicalTankHolder> result) {
        var tile = (TileEntityChemicalTank) (Object) this;
        var tanks = ArmoryTanks.of(tile.getBlockState().getBlock());
        if (tanks != null) {
            var builder = ChemicalTankHelper.forSideWithConfig(tile);
            chemicalTank = new RankedChemicalStorage(tanks, listener);
            builder.addTank(chemicalTank);
            result.setReturnValue(builder.build());
        }
    }

    @ModifyExpressionValue(method = {"lambda$new$0", "onUpdateServer"}, require = 2,
          at = @At(value = "INVOKE", target = "Lmekanism/common/tier/ChemicalTankTier;getOutput()J"))
    private long armory$output(long original) {
        var tanks = ArmoryTanks.of(((TileEntityChemicalTank) (Object) this).getBlockState().getBlock());
        return tanks == null ? original : tanks.chemicalRate();
    }

    @ModifyExpressionValue(method = "onUpdateServer", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/ChemicalTankTier;getStorage()J"))
    private long armory$dumpCapacity(long original) {
        return chemicalTank instanceof RankedChemicalStorage ? chemicalTank.getCapacity() : original;
    }
}
