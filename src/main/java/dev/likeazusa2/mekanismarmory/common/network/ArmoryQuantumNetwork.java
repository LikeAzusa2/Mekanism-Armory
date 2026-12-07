package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * MOD-bus registration of the two client-bound quantum visual payloads.
 *
 * <p>Both payloads are registered with NeoForge's actual {@code RegisterPayloadHandlersEvent} API for the play phase. The
 * handler runs on the main thread through {@link IPayloadContext#enqueueWork(Runnable)}. No client class is touched on a
 * dedicated server: the only reference to the client renderer is inside the nested {@link ClientDispatch}, reached only
 * after the runtime dist check.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class ArmoryQuantumNetwork {

    private static final String VERSION = "1";

    private ArmoryQuantumNetwork() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
              .playToClient(QuantumCutPayload.TYPE, QuantumCutPayload.STREAM_CODEC, ArmoryQuantumNetwork::handleCut)
              .playToClient(QuantumAnimationPayload.TYPE, QuantumAnimationPayload.STREAM_CODEC,
                    ArmoryQuantumNetwork::handleAnimation);
    }

    private static void handleCut(QuantumCutPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) {
                ClientDispatch.addCut(payload);
            }
        });
    }

    private static void handleAnimation(QuantumAnimationPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) {
                ClientDispatch.setAnimation(payload);
            }
        });
    }

    /**
     * Dedicated-server-safe client dispatch. This nested class has no static state and is only initialized when one of its
     * methods is actually invoked from the verified client branch above.
     */
    private static final class ClientDispatch {

        private static void addCut(QuantumCutPayload payload) {
            dev.likeazusa2.mekanismarmory.client.quantum.QuantumSlashRenderer.addCut(payload);
        }

        private static void setAnimation(QuantumAnimationPayload payload) {
            dev.likeazusa2.mekanismarmory.client.quantum.QuantumSlashRenderer.setAnimation(payload);
        }
    }
}
