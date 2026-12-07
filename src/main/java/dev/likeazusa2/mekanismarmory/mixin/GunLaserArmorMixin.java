package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.gun.GunDamage;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Exact native armor input of the rifle laser: applies the dissipation and refraction of the worn Mekanism laser armor
 * <b>before</b> the vanilla armor and toughness calculation and before the vanilla armor wear, and only for a running rifle
 * laser hit.
 *
 * <h2>Why this stage</h2>
 * <p>The native laser damage type is not an armor bypassing type (only radiation and sps are), so
 * {@code LivingEntity#actuallyHurt} reaches
 * {@code setReduction(Reduction.ARMOR, container.getNewDamage() - getDamageAfterArmorAbsorb(source, container.getNewDamage()))}.
 * That method is the native stage that calls {@code hurtArmor(source, damage)} first and then
 * {@code CombatRules#getDamageAfterAbsorb(this, damage, source, armor, toughness)}. The value it is given is therefore exactly
 * the post-shield damage of {@code LivingEntity#hurt} - the shield block stage runs before {@code actuallyHurt} - and it is
 * used for the armor/toughness reduction <em>and</em> for the native armor wear. Reducing that one input is the only place
 * that gives the correct order: shield, then laser dissipation/refraction, then vanilla armor and toughness, with the vanilla
 * armor worn by the already reduced energy. Correcting the armor reduction afterwards would keep wearing the armor with the
 * too large raw value, and reducing the statically quoted damage of the beam would ignore a shield block or alter the hurt
 * interval decision.
 *
 * <h2>What stays native</h2>
 * <p>Exactly one native {@code LivingEntity#hurt} is still performed per entity of the beam. This wrapper calls the original
 * method <b>exactly once</b> and only swaps its argument: the {@code Reduction.ARMOR} container value is still computed by
 * vanilla from the original result and the reduced input, {@code LivingDamageEvent.Pre}/{@code Post},
 * {@code LivingShieldBlockEvent} with its durability and statistics, enchantments, effects, absorption, the hurt interval,
 * the totem and the death message all run once and unmodified. No damage is applied here, nothing is cancelled, and no timer,
 * attribute, armor point or shield state is touched. A hit that is not a running rifle laser keeps the native input unchanged.
 *
 * <p>Like the other entrance of the damage pipeline this class lives in the dedicated {@code dev.likeazusa2.mekanismarmory.mixin}
 * package, because the fixed Sponge Mixin {@code MixinProcessor#applyMixins} rejects any class that is loaded directly and
 * lies in the configured mixin package without being a mixin. The shared {@code mekanismarmory.mixins.json} lists this class
 * by its simple name in the common mixins array.
 */
@Mixin(LivingEntity.class)
public abstract class GunLaserArmorMixin {

    @WrapMethod(method = "getDamageAfterArmorAbsorb(Lnet/minecraft/world/damagesource/DamageSource;F)F")
    private float mekanismarmory$laserArmorInput(DamageSource source, float damageValue, Operation<Float> original) {
        LivingEntity self = (LivingEntity) (Object) this;
        //Only a running rifle laser hit of this exact source and target is rewritten; every other call passes its own value
        float input = GunDamage.laserArmorInput(self, source, damageValue);
        //One original call, with either the reduced or the untouched input, so every native step runs exactly once
        return original.call(source, input);
    }
}
