package dev.likeazusa2.mekanismarmory.common.omega.ability;

import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * One real target of a Tactical Analysis scan, as it is exposed to the HUD and to tests.
 *
 * <p>The record carries only values that were read from the live server entity at scan time: the entity reference, its
 * current health, its current armor value and the real eye-to-hitbox distance. It never carries a client-supplied value and
 * it is never mutated after creation; a later scan simply produces a fresh list.
 *
 * @param entity   the scanned living entity (never {@code null})
 * @param health   the entity's current health at scan time, in half-hearts
 * @param armor    the entity's current armor value at scan time
 * @param distance the eye-to-nearest-hitbox distance at scan time, in blocks
 */
public record OmegaAbilityTarget(LivingEntity entity, float health, int armor, double distance) {

    /**
     * {@return the entity id of this target, used for stable ordering and HUD identity}
     */
    public int id() {
        return entity.getId();
    }

    /**
     * {@return the entity reference of this target, or {@code null} when it has since been removed}
     */
    @Nullable
    public LivingEntity liveEntity() {
        return entity.isRemoved() ? null : entity;
    }
}
