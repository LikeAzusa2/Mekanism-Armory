package dev.likeazusa2.mekanismarmory.mixin.client;

import dev.likeazusa2.mekanismarmory.client.sniper.SniperAmmoRadial;
import dev.likeazusa2.mekanismarmory.client.gun.GunMagazineRadial;
import mekanism.client.gui.GuiRadialSelector;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Replace only Armory ammunition slice icons; native selectors and the back button retain their rendering. */
@Mixin(value = GuiRadialSelector.class, remap = false)
public abstract class ArmoryAmmoRadialIconMixin {
    @Redirect(method = "render(Lnet/minecraft/client/gui/GuiGraphics;IIFFLmekanism/api/radial/RadialData;)V",
          at = @At(value = "INVOKE", ordinal = 1, remap = true,
                target = "Lnet/minecraft/client/gui/GuiGraphics;blit(Lnet/minecraft/resources/ResourceLocation;IIIIFFIIII)V"))
    private void armory$renderAmmoModel(GuiGraphics graphics, ResourceLocation texture, int x, int y, int width, int height,
          float u, float v, int uWidth, int vHeight, int textureWidth, int textureHeight) {
        if ((Object) this instanceof SniperAmmoRadial radial && radial.renderAmmoIcon(graphics, texture, x, y, width, height)) {
            return;
        }
        if ((Object) this instanceof GunMagazineRadial radial && radial.renderMagazineIcon(graphics, texture, x, y, width, height)) {
            return;
        }
        graphics.blit(texture, x, y, width, height, u, v, uWidth, vHeight, textureWidth, textureHeight);
    }
}
