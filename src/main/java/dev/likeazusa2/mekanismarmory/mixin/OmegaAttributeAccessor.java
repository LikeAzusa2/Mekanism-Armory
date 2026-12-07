package dev.likeazusa2.mekanismarmory.mixin;

import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = AttributeInstance.class, remap = false)
public interface OmegaAttributeAccessor {
    @Accessor("baseValue") double armory$rawBase();
    @Accessor("dirty") boolean armory$attributeDirty();
    @Accessor("dirty") void armory$attributeDirty(boolean dirty);
    @Accessor("cachedValue") double armory$cachedValue();
    @Accessor("cachedValue") void armory$cachedValue(double value);
    @Accessor("modifierById") Map<ResourceLocation, AttributeModifier> armory$modifiers();
    @Accessor("modifiersByOperation") Map<AttributeModifier.Operation, Map<ResourceLocation, AttributeModifier>> armory$operations();
    @Accessor("permanentModifiers") Map<ResourceLocation, AttributeModifier> armory$permanent();
    @Invoker("calculateValue") double armory$calculateValue();
}
