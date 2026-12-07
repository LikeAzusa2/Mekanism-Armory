package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperActions;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class SniperNetwork {
    private SniperNetwork() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("5")
              .playToServer(SniperControlPayload.TYPE, SniperControlPayload.STREAM_CODEC, SniperNetwork::handleControl)
              .playToClient(SniperStatePayload.TYPE, SniperStatePayload.STREAM_CODEC, SniperNetwork::handleState)
              .playToClient(SniperShotPayload.TYPE, SniperShotPayload.STREAM_CODEC, SniperNetwork::handleShot)
              .playToClient(SniperImpactPayload.TYPE, SniperImpactPayload.STREAM_CODEC, SniperNetwork::handleImpact);
    }

    public static void broadcast(ServerPlayer player, SniperStatePayload snapshot) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, snapshot);
    }

    public static void send(ServerPlayer observer, SniperStatePayload snapshot) {
        PacketDistributor.sendToPlayer(observer, snapshot);
    }

    private static void handleControl(SniperControlPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                switch (payload.action()) {
                    case CHARGE_DOWN -> SniperActions.setCharging(player, true);
                    case CHARGE_RELEASE -> SniperActions.setCharging(player, false);
                    case CANCEL -> SniperActions.cancel(player);
                    case RELOAD -> SniperActions.reload(player);
                    case LOAD_STARPIERCER -> SniperActions.reload(player, dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType.STARPIERCER);
                    case LOAD_NULLPOINT -> SniperActions.reload(player, dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType.NULLPOINT);
                }
            }
        });
    }

    private static void handleState(SniperStatePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) ClientDispatch.onState(payload);
        });
    }

    private static void handleShot(SniperShotPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> { if (FMLEnvironment.dist.isClient()) ClientDispatch.onShot(payload); });
    }

    private static void handleImpact(SniperImpactPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> { if (FMLEnvironment.dist.isClient()) ClientDispatch.onImpact(payload); });
    }

    private static final class ClientDispatch {
        private static void onShot(SniperShotPayload payload) {
            dev.likeazusa2.mekanismarmory.client.sniper.SniperShotEffects.onShot(payload);
        }
        private static void onImpact(SniperImpactPayload payload) {
            dev.likeazusa2.mekanismarmory.client.sniper.SniperShotEffects.onImpact(payload);
        }
        private static void onState(SniperStatePayload payload) {
            dev.likeazusa2.mekanismarmory.client.sniper.SniperClientState.onState(payload);
        }
    }
}
