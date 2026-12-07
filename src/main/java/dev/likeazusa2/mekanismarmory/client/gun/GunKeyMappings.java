package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * MOD-bus registration of the Meka-Rifle key mappings.
 *
 * <p>{@link RegisterKeyMappingsEvent} is a mod-bus (loading) event and must not be subscribed from a game-bus class, so this
 * small class owns it while {@link GunInputHandler} keeps all runtime input logic on the game bus.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class GunKeyMappings {

    private GunKeyMappings() {
    }

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(GunInputHandler.RELOAD_KEY);
    }
}
