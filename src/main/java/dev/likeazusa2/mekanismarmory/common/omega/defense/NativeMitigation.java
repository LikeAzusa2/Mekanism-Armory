package dev.likeazusa2.mekanismarmory.common.omega.defense;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

/** Read-only projection of the pinned native reductions; never damages armor, changes absorption or awards statistics. */
final class NativeMitigation {
    private NativeMitigation() {}

    static float healthDamage(LivingEntity entity, DamageSource source, float amount) {
        if (!(amount > 0)) return 0;
        if (!source.is(DamageTypeTags.BYPASSES_ARMOR)) {
            amount = CombatRules.getDamageAfterAbsorb(entity, amount, source, entity.getArmorValue(),
                  (float) entity.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
        }
        if (!source.is(DamageTypeTags.BYPASSES_EFFECTS)) {
            var resistance = entity.getEffect(MobEffects.DAMAGE_RESISTANCE);
            if (resistance != null && !source.is(DamageTypeTags.BYPASSES_RESISTANCE)) {
                amount = Math.max(0, amount * (25 - (resistance.getAmplifier() + 1) * 5) / 25);
            }
            if (amount > 0 && !source.is(DamageTypeTags.BYPASSES_ENCHANTMENTS) && entity.level() instanceof ServerLevel level) {
                float protection = EnchantmentHelper.getDamageProtection(level, entity, source);
                if (protection > 0) amount = CombatRules.getDamageAfterMagicAbsorb(amount, protection);
            }
        }
        return Math.max(0, amount - entity.getAbsorptionAmount());
    }
}
