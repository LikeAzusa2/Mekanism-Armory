package dev.likeazusa2.mekanismarmory.common.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Serverbound intent of the Meka-Rifle trigger and reload.
 *
 * <p>This is the <em>only</em> client-to-server gun message. It carries nothing but an {@link Action}: no target, no
 * position, no direction, no damage amount and no shot count. The server derives every authoritative value from the
 * player's own state (main-hand stack, look direction, cooldown, resources), so a forged or replayed control packet can
 * never move a hit, change a damage value or spend resources the server did not itself validate.
 *
 * <p>The wire form is the declaration ordinal of {@link Action}; the decoder rejects any ordinal outside the enum, so an
 * unknown intent can never be silently mapped onto a real one. The four allowed intents are exactly
 * {@code FIRE_DOWN}, {@code FIRE_UP}, {@code RELOAD} and {@code CANCEL_RELOAD}.
 */
public record GunControlPayload(Action action) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<GunControlPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "gun_control"));

    public static final StreamCodec<FriendlyByteBuf, GunControlPayload> STREAM_CODEC = StreamCodec.of(
          GunControlPayload::encode, GunControlPayload::decode);

    public GunControlPayload {
        if (action == null) {
            throw new IllegalArgumentException("action must not be null");
        }
    }

    @Override
    public CustomPacketPayload.Type<GunControlPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, GunControlPayload payload) {
        buffer.writeByte(payload.action.ordinal());
    }

    private static GunControlPayload decode(FriendlyByteBuf buffer) {
        int ordinal = buffer.readUnsignedByte();
        Action[] actions = Action.values();
        if (ordinal < 0 || ordinal >= actions.length) {
            throw new IllegalArgumentException("Unknown gun control action " + ordinal);
        }
        return new GunControlPayload(actions[ordinal]);
    }

    /**
     * The complete, closed set of client intents. Declaration order is the wire order used by the codec; it must never be
     * reordered without a protocol version bump.
     */
    public enum Action {
        /** The trigger was pressed (or its 5-tick heartbeat): start / keep the latched firing. */
        FIRE_DOWN,
        /** The trigger was released: stop the latched firing once. */
        FIRE_UP,
        /** The reload key was pressed: begin a reload of the current ammo slot. */
        RELOAD,
        /**
         * A local client screen was opened: cancel the pending reload of the exact rifle the server still validates in the
         * main hand. This is deliberately not mapped onto {@code FIRE_UP}, because the same release is also sent for an
         * ordinary trigger release and must never cancel a reload by itself.
         */
        CANCEL_RELOAD
    }
}
