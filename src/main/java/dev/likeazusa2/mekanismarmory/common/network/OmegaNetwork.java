package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.omega.ability.OmegaAbilities;
import dev.likeazusa2.mekanismarmory.common.omega.ability.VectorFoldAbility;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * MOD-bus registration and the send facade of the Omega ability network protocol.
 *
 * <p>One serverbound intent payload ({@link OmegaAbilityPayload}, fold-only) and owner-only feedback payloads
 * ({@link OmegaAbilityFeedbackPayload}, finite recoil/aim feedback) are registered on a dedicated protocol
 * namespace/version. The serverbound handler forwards the single allowed intent to {@link OmegaAbilities#fold}; it never
 * reads a coordinate, direction, target or amount from the packet because the packet does not carry any.
 *
 * <p>There is deliberately no ADS heartbeat: the native server ADS use of the rifle and the native sniper charge phase are
 * the only aiming authority, and the Fire Control assist is applied server-side inside the shot pipeline. The client never
 * needs to grant or report ADS, so the fold is the only client-to-server message.
 *
 * <p>This is common code. The only reference to a client class is inside the nested {@link ClientDispatch}, reached only
 * after the runtime dist check, so a dedicated server never loads a client class.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class OmegaNetwork {

    /** Protocol version of the Omega ability channel; bump on any wire change. */
    private static final String VERSION = "3";

    private OmegaNetwork() {
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
              .playToServer(OmegaAbilityPayload.TYPE, OmegaAbilityPayload.STREAM_CODEC, OmegaNetwork::handleIntent)
              .playToClient(OmegaAbilityFeedbackPayload.TYPE, OmegaAbilityFeedbackPayload.STREAM_CODEC,
                    OmegaNetwork::handleFeedback)
              .playToClient(FoldFeedbackPayload.TYPE, FoldFeedbackPayload.STREAM_CODEC,
                    (payload, context) -> context.enqueueWork(() -> {
                        if (FMLEnvironment.dist.isClient()) ClientDispatch.onFold(payload);
                    }))
              .playToClient(OmegaScanPayload.TYPE, OmegaScanPayload.STREAM_CODEC, OmegaNetwork::handleScan);
    }

    /**
     * Sends the bounded Tactical Analysis scan result to the scanning player only.
     *
     * <p>Called by the server driver after a real scan. The payload is bounded and every value is finite, so it can never
     * poison the HUD. A player without a live connection (for example in a GameTest) is skipped silently.
     *
     * @param player   the scanning player
     * @param payload  the scan payload
     */
    public static void sendScan(ServerPlayer player, OmegaScanPayload payload) {
        if (player == null || payload == null || player.connection == null) {
            return;
        }
        PacketDistributor.sendToPlayer(player, payload);
    }

    /**
     * Sends finite Fire Control feedback (recoil impulse and applied aim correction) to the shooter only.
     *
     * <p>Called by the parent after a successful shot. The payload clamps every value to a finite range, so a malformed
     * producer can never send a non-finite impulse. The client uses it only for cosmetic recoil feedback, never for a camera
     * aim correction.
     *
     * @param shooter       the exact shooter
     * @param recoilImpulse the recoil impulse, {@code 0..1}
     * @param aimDegrees    the applied aim correction in degrees
     */
    public static void sendFeedback(ServerPlayer shooter, java.util.UUID shot, float recoilImpulse, float aimDegrees) {
        if (shooter == null || shooter.connection == null || shot == null) {
            return;
        }
        PacketDistributor.sendToPlayer(shooter, new OmegaAbilityFeedbackPayload(shooter.getId(), shot, recoilImpulse,
              aimDegrees, shooter.level().getGameTime()));
    }

    private static void handleIntent(OmegaAbilityPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (payload.action() == OmegaAbilityPayload.Action.FOLD) {
                OmegaAbilities.fold(player);
                int ticks = VectorFoldAbility.cooldownRemaining(player);
                if (ticks > 0 || VectorFoldAbility.range(player) > 0) {
                    long readyAt = ticks == 0 ? 0 : player.level().getGameTime() + ticks;
                    PacketDistributor.sendToPlayer(player, new FoldFeedbackPayload(readyAt));
                }
            }
        });
    }

    private static void handleFeedback(OmegaAbilityFeedbackPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) {
                ClientDispatch.onFeedback(payload);
            }
        });
    }

    private static void handleScan(OmegaScanPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) {
                ClientDispatch.onScan(payload);
            }
        });
    }

    /**
     * Dedicated-server-safe client dispatch. This nested class has no static state and is only initialized when one of its
     * methods is actually invoked from the verified client branch above.
     */
    private static final class ClientDispatch {

        private static void onFold(FoldFeedbackPayload payload) {
            dev.likeazusa2.mekanismarmory.client.omega.input.FoldHud.onFeedback(payload.readyAt());
        }

        private static void onFeedback(OmegaAbilityFeedbackPayload payload) {
            dev.likeazusa2.mekanismarmory.client.omega.input.OmegaAbilityClientState.onFeedback(payload);
        }

        private static void onScan(OmegaScanPayload payload) {
            dev.likeazusa2.mekanismarmory.client.omega.input.OmegaAbilityClientState.onScan(payload);
        }
    }
}
