package dev.likeazusa2.mekanismarmory.mixin.client;

import dev.likeazusa2.mekanismarmory.client.sniper.SniperAmmoRadial;
import dev.likeazusa2.mekanismarmory.client.gun.GunMagazineRadial;
import mekanism.client.ClientTickHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.entity.EquipmentSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only the R-owned selector opts out of Mek's native-key close/replacement branch. No key mapping is spoofed. */
@Mixin(value = ClientTickHandler.class, remap = false)
public abstract class ArmoryAmmoRadialTickMixin {
    @Inject(method = "updateSelectorRenderer", at = @At("HEAD"), cancellable = true)
    private void armory$keepAmmoSelector(EquipmentSlot slot, CallbackInfoReturnable<Boolean> cir) {
        if (Minecraft.getInstance().screen instanceof SniperAmmoRadial || Minecraft.getInstance().screen instanceof GunMagazineRadial) cir.setReturnValue(true);
    }

    @Redirect(method = "onTick", at = @At(value = "INVOKE",
          target = "Lnet/minecraft/client/Minecraft;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V", remap = true))
    private void armory$closeOnlyNativeSelector(Minecraft minecraft, Screen next) {
        if (!(minecraft.screen instanceof SniperAmmoRadial || minecraft.screen instanceof GunMagazineRadial)) minecraft.setScreen(next);
    }
}
