package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import mekanism.common.registration.MekanismDeferredHolder;
import mekanism.common.registration.impl.DataComponentDeferredRegister;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.resources.ResourceLocation;

/** Native item component keeps the selected operation when a machine is moved. */
public final class ArmoryIndustryData {
    public static final DataComponentDeferredRegister DATA_COMPONENTS = new DataComponentDeferredRegister(MekanismArmory.MOD_ID);
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<ResourceLocation>> PROGRAM =
          DATA_COMPONENTS.simple("industry_program", builder -> builder.persistent(ResourceLocation.CODEC)
                .networkSynchronized(ResourceLocation.STREAM_CODEC));

    private ArmoryIndustryData() {
    }
}
