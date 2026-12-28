package dev.likeazusa2.mekanismarmory.client.omega.input;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * MOD-bus registration of the Omega ability key mappings.
 *
 * <p>{@link RegisterKeyMappingsEvent} is a mod-bus (loading) event and must not be subscribed from a game-bus class, so this
 * small class owns it while {@link OmegaAbilityInput} keeps all runtime input logic on the game bus. The default key is
 * {@code Z} and it is fully remappable through the native controls screen.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class OmegaAbilityKeyMappings {

    private OmegaAbilityKeyMappings() {
    }

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(OmegaAbilityInput.FOLD_KEY);
        event.register(dev.likeazusa2.mekanismarmory.client.horizon.HorizonRecall.KEY);
    }
}
