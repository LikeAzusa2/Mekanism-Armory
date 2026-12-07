package dev.mekanismarmory.client.gun.fx;

import dev.mekanismarmory.MekanismArmory;
import dev.mekanismarmory.client.gun.GunSounds;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class RifleParticleResources {
    private RifleParticleResources() {
    }

    @SubscribeEvent
    public static void providers(RegisterParticleProvidersEvent event) {
        for (RifleParticles.Kind kind : RifleParticles.Kind.values()) {
            event.registerSpriteSet(kind.type(), sprites -> new RifleParticles.Provider(kind, sprites));
        }
    }

    @SubscribeEvent
    public static void reloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            RifleParticles.clear();
            GunSounds.clear();
        });
    }
}
