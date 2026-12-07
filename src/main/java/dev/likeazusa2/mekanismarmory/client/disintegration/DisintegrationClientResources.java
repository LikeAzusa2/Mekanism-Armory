package dev.likeazusa2.mekanismarmory.client.disintegration;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class DisintegrationClientResources {
    private DisintegrationClientResources() {}

    /** Shader suppliers are rebound by GameRenderer after this event; world takeover must survive it. */
    @SubscribeEvent
    public static void reload(RegisterShadersEvent event) { DisintegrationRenderer.reloadMaterials(); }
}
