package dev.likeazusa2.mekanismarmory.common.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * The single serverbound Omega ability intent: the Vector Fold request.
 *
 * <p>This is a deliberately closed intent payload. It carries nothing but an {@link Action}: no coordinate, no direction, no
 * target and no amount. The server derives the fold endpoint from the player's own authoritative look and validates the
 * whole landing box itself, so a forged or replayed packet can never move the player anywhere the server did not prove legal.
 *
 * <p>There is intentionally no ADS heartbeat: the native server ADS use of the rifle and the native sniper charge phase are
 * the only aiming authority, and the Fire Control assist is applied server-side inside the shot pipeline. The client never
 * needs to tell the server that it is aiming, so the fold is the only client-to-server message of this channel.
 */
public record OmegaAbilityPayload(Action action) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<OmegaAbilityPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "omega_ability"));

    public static final StreamCodec<FriendlyByteBuf, OmegaAbilityPayload> STREAM_CODEC = StreamCodec.of(
          OmegaAbilityPayload::encode, OmegaAbilityPayload::decode);

    public OmegaAbilityPayload {
        if (action == null) {
            throw new IllegalArgumentException("action must not be null");
        }
    }

    @Override
    public CustomPacketPayload.Type<OmegaAbilityPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, OmegaAbilityPayload payload) {
        buffer.writeByte(payload.action.ordinal());
    }

    private static OmegaAbilityPayload decode(FriendlyByteBuf buffer) {
        int ordinal = buffer.readUnsignedByte();
        Action[] actions = Action.values();
        if (ordinal < 0 || ordinal >= actions.length) {
            throw new IllegalArgumentException("Unknown omega ability action " + ordinal);
        }
        return new OmegaAbilityPayload(actions[ordinal]);
    }

    /**
     * The complete, closed set of client intents. Declaration order is the wire order; it must never be reordered without a
     * protocol version bump.
     */
    public enum Action {
        /** The remappable fold key was pressed: attempt one Vector Fold teleport. */
        FOLD
    }
}
