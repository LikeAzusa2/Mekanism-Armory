package dev.likeazusa2.mekanismarmory.common.network;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Narrow server-to-client visual stop state for a continuous laser or radiation beam. */
public record GunBeamStopPayload(int shooterId, UUID shooterUuid, long lastAcceptedShot) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<GunBeamStopPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "gun_beam_stop"));
    public static final StreamCodec<FriendlyByteBuf, GunBeamStopPayload> STREAM_CODEC = StreamCodec.of(
          GunBeamStopPayload::encode, GunBeamStopPayload::decode);

    public GunBeamStopPayload {
        if (shooterId < 0) {
            throw new IllegalArgumentException("shooterId must be non-negative");
        }
        if (shooterUuid == null) {
            throw new IllegalArgumentException("shooterUuid must not be null");
        }
        if (lastAcceptedShot < 0) {
            throw new IllegalArgumentException("lastAcceptedShot must be non-negative");
        }
    }

    @Override
    public CustomPacketPayload.Type<GunBeamStopPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, GunBeamStopPayload payload) {
        buffer.writeVarInt(payload.shooterId);
        buffer.writeUUID(payload.shooterUuid);
        buffer.writeVarLong(payload.lastAcceptedShot);
    }

    private static GunBeamStopPayload decode(FriendlyByteBuf buffer) {
        int shooterId = buffer.readVarInt();
        UUID shooterUuid = buffer.readUUID();
        return new GunBeamStopPayload(shooterId, shooterUuid, buffer.readVarLong());
    }
}
