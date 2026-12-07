package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import mekanism.common.item.gear.ItemMekaSuitArmor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.damagesource.DamageSource;

/** Keep native module-specific absorption; only the ordinary Omega share is paid by the Omega pipeline. */
@Mixin(value = ItemMekaSuitArmor.class, remap = false)
public abstract class OmegaNativeAbsorptionMixin {
    @WrapMethod(method = "getDamageAbsorbed")
    private static float armory$addOmegaShares(Player player, DamageSource source, float amount, Operation<Float> original) {
        float nativeRatio = original.call(player, source, amount);
        return OmegaDefense.withNativeAbsorption(player, source, amount, nativeRatio);
    }

    @WrapOperation(method = "getDamageAbsorbed", at = @At(value = "FIELD",
          target = "Lmekanism/common/item/gear/ItemMekaSuitArmor;absorption:F"))
    private static float armory$ordinaryShare(ItemMekaSuitArmor armor, Operation<Float> original) {
        return armor instanceof OmegaArmorItem ? 0F : original.call(armor);
    }
}
