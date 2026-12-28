package dev.likeazusa2.mekanismarmory.mixin;

import mekanism.common.capabilities.energy.EnergyCubeEnergyContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = EnergyCubeEnergyContainer.class, remap = false)
public interface CubeRateAccessor {
    @Mutable
    @Accessor("rate")
    void armory$rate(java.util.function.LongSupplier value);
}
