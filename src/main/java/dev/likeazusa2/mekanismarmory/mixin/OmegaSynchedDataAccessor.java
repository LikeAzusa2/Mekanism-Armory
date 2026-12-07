package dev.likeazusa2.mekanismarmory.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = SynchedEntityData.class, remap = false)
public interface OmegaSynchedDataAccessor {
    @Accessor("isDirty") void armory$dirty(boolean dirty);
    @Invoker("getItem") <T> SynchedEntityData.DataItem<T> armory$item(EntityDataAccessor<T> accessor);
}
