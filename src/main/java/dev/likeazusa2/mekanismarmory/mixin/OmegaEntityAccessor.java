package dev.likeazusa2.mekanismarmory.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Entity.class, remap = false)
public interface OmegaEntityAccessor {
    @Accessor("removalReason") Entity.RemovalReason armory$rawRemovalReason();
    @Accessor("removalReason") void armory$rawRemovalReason(Entity.RemovalReason reason);
}
