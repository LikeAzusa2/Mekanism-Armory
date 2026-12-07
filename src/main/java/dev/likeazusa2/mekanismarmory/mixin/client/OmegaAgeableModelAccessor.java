package dev.likeazusa2.mekanismarmory.mixin.client;

import net.minecraft.client.model.AgeableListModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Native model scale values used by the armor layer, without assuming a humanoid's defaults. */
@Mixin(value = AgeableListModel.class, remap = false)
public interface OmegaAgeableModelAccessor {
    @Accessor("babyBodyScale")
    float armory$babyBodyScale();

    @Accessor("bodyYOffset")
    float armory$bodyYOffset();
}
