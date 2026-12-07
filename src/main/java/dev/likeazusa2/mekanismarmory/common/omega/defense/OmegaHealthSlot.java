package dev.likeazusa2.mekanismarmory.common.omega.defense;

import net.minecraft.world.entity.LivingEntity;

/** Owner link on the one native health DataItem, not a global registry of entity data. */
public interface OmegaHealthSlot {
    void armory$bindHealthOwner(LivingEntity owner);
}
