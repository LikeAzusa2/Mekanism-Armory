package dev.likeazusa2.mekanismarmory.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.likeazusa2.mekanismarmory.common.tank.RankedChemicalStorage;
import mekanism.api.chemical.IChemicalTank;
import mekanism.client.gui.GuiChemicalTank;
import mekanism.client.gui.element.GuiInnerScreen;
import mekanism.common.MekanismLang;
import mekanism.common.util.text.TextUtils;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = GuiChemicalTank.class, remap = false)
abstract class ArmoryChemicalTankGuiMixin {
    @ModifyExpressionValue(method = "addGuiElements", at = @At(value = "NEW", target = "Lmekanism/client/gui/element/GuiInnerScreen;"))
    private GuiInnerScreen armory$fitCapacity(GuiInnerScreen screen) {
        var tank = ((GuiChemicalTank) (Object) this).getTileEntity().getChemicalTank();
        if (tank instanceof RankedChemicalStorage) {
            // Measure once on GUI construction, allowing for the native five-pixel padding on each side.
            String capacity = TextUtils.format(tank.getCapacity());
            int width = Minecraft.getInstance().font.width(MekanismLang.GENERIC_FRACTION.translate(capacity, capacity));
            int available = screen.getWidth() - 12;
            if (width * 0.8F > available) {
                screen.textScale((float) available / width);
            }
        }
        return screen;
    }

    @ModifyExpressionValue(method = "lambda$addGuiElements$0", at = @At(value = "INVOKE", target = "Lmekanism/common/tier/ChemicalTankTier;getStorage()J"))
    private long armory$emptyCapacity(long original, @Local IChemicalTank tank) {
        return tank instanceof RankedChemicalStorage ? tank.getCapacity() : original;
    }
}
