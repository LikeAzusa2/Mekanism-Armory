package dev.likeazusa2.mekanismarmory.common.omega.defense;

import net.minecraft.world.entity.LivingEntity;

/** Weak owner association on the native attribute map of a relevant wearer. */
public interface OmegaAttributeOwner {
    void armory$bindAttributeOwner(LivingEntity owner);
}
