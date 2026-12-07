package dev.likeazusa2.mekanismarmory.mixin.client;

import dev.likeazusa2.mekanismarmory.client.weapon.WeaponHud;
import java.util.ArrayList;
import java.util.List;
import mekanism.api.gear.IHUDElement;
import mekanism.common.content.gear.ModuleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Remains client-only even though the native immutable module container is a common class. */
@Mixin(value = ModuleContainer.class, remap = false)
public abstract class WeaponHudMixin {
    @Inject(method = "getHUDElements", at = @At("RETURN"), cancellable = true, remap = false)
    private void mekanismarmory$appendWeaponHud(Player player, ItemStack stack, CallbackInfoReturnable<List<IHUDElement>> cir) {
        List<IHUDElement> additions = WeaponHud.elements(player, stack);
        if (!additions.isEmpty()) {
            List<IHUDElement> combined = new ArrayList<>(cir.getReturnValue());
            combined.addAll(additions);
            cir.setReturnValue(combined);
        }
    }
}
