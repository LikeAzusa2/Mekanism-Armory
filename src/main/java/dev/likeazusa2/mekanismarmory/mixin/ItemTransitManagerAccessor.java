package dev.likeazusa2.mekanismarmory.mixin;

import java.util.Map;
import java.util.Set;
import mekanism.common.content.transporter.TransporterManager;
import mekanism.common.content.transporter.TransporterStack;
import net.minecraft.core.GlobalPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = TransporterManager.class, remap = false)
public interface ItemTransitManagerAccessor {
    @Accessor("flowingStacks")
    static Map<GlobalPos, Set<TransporterStack>> armory$flowing() {
        throw new AssertionError();
    }
}
