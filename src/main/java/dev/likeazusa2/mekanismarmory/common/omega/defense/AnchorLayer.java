package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Continuity Anchor lethal-prevention layer (chest, max 1).
 *
 * <p>The anchor does not reduce ordinary damage. It prevents one independently confirmed <em>lethal</em> transaction of the
 * wearer by paying {@value OmegaDefense#ANCHOR_COST} J and restoring the exact health that transaction started from, so it is
 * neither a free full heal nor a free invulnerability window. A transaction is:
 * <ul>
 *     <li>the final health write of a native hit that really reaches zero health (post armour, enchantment and absorption),</li>
 *     <li>a direct lethal {@code setHealth} call,</li>
 *     <li>a {@code die} call, including {@code /kill},</li>
 *     <li>an identified combat removal of a live wearer.</li>
 * </ul>
 *
 * <h2>Availability and category flags</h2>
 * The anchor needs only the chest module to be installed and enabled. It needs no full set: the full set only unlocks the shared
 * defense payment and the {@value OmegaDefense#CORE_CAPACITY} point core shield. {@code anchor_direct} gates ordinary lethal
 * damage and direct health writes/deaths, {@code anchor_command} gates a command kill ({@code GENERIC_KILL}) and
 * {@code anchor_removal} gates an identified combat removal on its own. A path whose flag is off is never prevented, and the
 * saving layers keep working in that case because no reservation is made for it.
 *
 * <h2>Dedup</h2>
 * Deduplication is done by {@link OmegaDefense} on the actual invocation frame of one native hit, not on a
 * {@link DamageSource} identity: the health write, the death and the removal of one frame share one charge, while two
 * independent hits of the same tick - even ones that reuse the very same {@code DamageSource} object - are two frames and are
 * charged twice. A direct operation outside any frame owns its own transaction snapshot and never reuses another operation's.
 */
final class AnchorLayer {

    private static final String ANCHOR_DIRECT = "anchor_direct";
    private static final String ANCHOR_REMOVAL = "anchor_removal";
    private static final String ANCHOR_COMMAND = "anchor_command";

    private AnchorLayer() {
    }

    /** {@return whether the wearer has an enabled Continuity Anchor module on the chest piece}. */
    static boolean hasAnchor(LivingEntity entity) {
        return entity != null && OmegaDefense.installedCount(entity, Kind.CONTINUITY_ANCHOR) > 0;
    }

    /**
     * {@return whether the flag of the category this source belongs to is enabled}.
     *
     * @param entity wearer
     * @param source exact source of the operation, or {@code null} for a direct write/death with no source
     */
    static boolean categoryEnabled(LivingEntity entity, @Nullable DamageSource source) {
        if (source == null) {
            //A direct health write or a direct death has no source and is the direct path
            return OmegaDefense.flag(entity, Kind.CONTINUITY_ANCHOR, ANCHOR_DIRECT);
        }
        if (isCommand(source)) {
            //A command kill is its own category: an ordinary lethal hit must not be gated by it and vice versa
            return OmegaDefense.flag(entity, Kind.CONTINUITY_ANCHOR, ANCHOR_COMMAND);
        }
        return OmegaDefense.flag(entity, Kind.CONTINUITY_ANCHOR, ANCHOR_DIRECT);
    }

    /** {@return whether the removal path is enabled on its own flag only}. */
    static boolean removalEnabled(LivingEntity entity) {
        return hasAnchor(entity) && OmegaDefense.flag(entity, Kind.CONTINUITY_ANCHOR, ANCHOR_REMOVAL);
    }

    /** {@return whether this exact source is a command kill}. */
    static boolean isCommand(DamageSource source) {
        return source.is(DamageTypes.GENERIC_KILL);
    }

    /**
     * {@return whether a real worn chest piece can pay one prevention right now}.
     *
     * <p>This is the live availability used for the plan reservation; it reads the same chain {@link #pay} extracts from.
     */
    static boolean canPay(LivingEntity entity) {
        return OmegaEnergy.available(entity, EquipmentSlot.CHEST, true) >= OmegaDefense.ANCHOR_COST;
    }

    /**
     * Pays exactly one prevention from the real chest defense chain.
     *
     * @return {@code true} if the whole {@value OmegaDefense#ANCHOR_COST} J were really extracted
     */
    static boolean pay(LivingEntity entity) {
        if (!OmegaEnergy.pay(entity, EquipmentSlot.CHEST, OmegaDefense.ANCHOR_COST, true)) return false;
        ArmorySounds.alarm(entity, ArmorySounds.OMEGA_ANCHOR);
        return true;
    }

    /**
     * Restores the finite positive health the transaction started from, without exceeding the live maximum health and without
     * ever lowering a higher live value.
     */
    static void restore(LivingEntity entity, float preHealth) {
        float max = entity.getMaxHealth();
        float target = preHealth > 0.0F && Float.isFinite(preHealth) ? preHealth : 1.0F;
        if (max > 0.0F && Float.isFinite(max)) {
            target = Math.min(target, max);
        }
        if (!(target > 0.0F)) {
            target = 1.0F;
        }
        float current = entity.getHealth();
        if (!Float.isFinite(current) || current < target) {
            OmegaDefense.writeHealthDurably(entity, target);
        }
    }
}
