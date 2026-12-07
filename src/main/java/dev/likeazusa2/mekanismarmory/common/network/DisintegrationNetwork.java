package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class DisintegrationNetwork {
    private DisintegrationNetwork() {}

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(DisintegrationPayload.TYPE, DisintegrationPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (FMLEnvironment.dist.isClient()) ClientDispatch.receive(payload);
                }));
    }

    private static final class ClientDispatch {
        static void receive(DisintegrationPayload payload) {
            dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationRenderer.receive(payload);
        }
    }
}
