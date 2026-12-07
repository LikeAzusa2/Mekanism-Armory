package dev.likeazusa2.mekanismarmory.mixin.client;

import mekanism.api.radial.mode.IRadialMode;
import mekanism.client.gui.GuiRadialSelector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = GuiRadialSelector.class, remap = false)
public interface ArmoryAmmoRadialAccessor {
    @Accessor("selection") IRadialMode armory$getSelection();
    @Accessor("selection") void armory$setSelection(IRadialMode selection);
}
