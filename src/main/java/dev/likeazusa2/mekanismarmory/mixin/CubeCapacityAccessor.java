package dev.likeazusa2.mekanismarmory.mixin;

import mekanism.common.capabilities.energy.BasicEnergyContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = BasicEnergyContainer.class, remap = false)
public interface CubeCapacityAccessor {
    @Mutable
    @Accessor("maxEnergy")
    void armory$capacity(long value);
}
