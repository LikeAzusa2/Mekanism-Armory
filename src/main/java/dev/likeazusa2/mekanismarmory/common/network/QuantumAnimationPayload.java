package dev.likeazusa2.mekanismarmory.common.network;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-bound lifecycle event of one player's quantum slash action.
 *
 * <p>{@code sequence} is monotonic per emitted action and identifies the START and its single terminal event.
 * {@code startTick/startYaw/startPitch} are fixed when the charge starts; {@code eventTick/eventYaw/eventPitch} describe
 * the terminal release or cancellation. Every payload is validated at construction, including the stage ordinal, so an
 * invalid packet cannot revive a client action.
 */
public record QuantumAnimationPayload(int playerId, UUID playerUuid, int sequence, Stage stage,
                                     long startTick, float startYaw, float startPitch,
                                     long eventTick, float eventYaw, float eventPitch) implements CustomPacketPayload {

    private static final long MAX_TICK = 9_000_000_000_000_000_000L;
    private static final float MAX_YAW = 180.0F;
    private static final float MAX_PITCH = 90.0F;

    public static final CustomPacketPayload.Type<QuantumAnimationPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "quantum_animation"));

    public static final StreamCodec<FriendlyByteBuf, QuantumAnimationPayload> STREAM_CODEC = StreamCodec.of(
          QuantumAnimationPayload::encode, QuantumAnimationPayload::decode);

    public QuantumAnimationPayload {
        if (playerId < 0) {
            throw new IllegalArgumentException("playerId must be non-negative");
        }
        if (playerUuid == null) {
            throw new IllegalArgumentException("playerUuid must not be null");
        }
        if (sequence < 0) {
            throw new IllegalArgumentException("sequence must be non-negative");
        }
        if (stage == null) {
            throw new IllegalArgumentException("stage must not be null");
        }
        requireTick(startTick, "startTick");
        requireTick(eventTick, "eventTick");
        if (eventTick < startTick) {
            throw new IllegalArgumentException("eventTick must not precede startTick");
        }
        requireAngle(startYaw, MAX_YAW, "startYaw");
        requireAngle(startPitch, MAX_PITCH, "startPitch");
        requireAngle(eventYaw, MAX_YAW, "eventYaw");
        requireAngle(eventPitch, MAX_PITCH, "eventPitch");
    }

    @Override
    public CustomPacketPayload.Type<QuantumAnimationPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, QuantumAnimationPayload payload) {
        buffer.writeVarInt(payload.playerId);
        buffer.writeUUID(payload.playerUuid);
        buffer.writeVarInt(payload.sequence);
        buffer.writeByte(payload.stage.ordinal());
        buffer.writeVarLong(payload.startTick);
        buffer.writeFloat(payload.startYaw);
        buffer.writeFloat(payload.startPitch);
        buffer.writeVarLong(payload.eventTick);
        buffer.writeFloat(payload.eventYaw);
        buffer.writeFloat(payload.eventPitch);
    }

    private static QuantumAnimationPayload decode(FriendlyByteBuf buffer) {
        int playerId = buffer.readVarInt();
        UUID playerUuid = buffer.readUUID();
        int sequence = buffer.readVarInt();
        int stageOrdinal = buffer.readUnsignedByte();
        Stage[] stages = Stage.values();
        if (stageOrdinal < 0 || stageOrdinal >= stages.length) {
            throw new IllegalArgumentException("Unknown quantum animation stage " + stageOrdinal);
        }
        long startTick = buffer.readVarLong();
        float startYaw = buffer.readFloat();
        float startPitch = buffer.readFloat();
        long eventTick = buffer.readVarLong();
        float eventYaw = buffer.readFloat();
        float eventPitch = buffer.readFloat();
        return new QuantumAnimationPayload(playerId, playerUuid, sequence, stages[stageOrdinal], startTick,
              startYaw, startPitch, eventTick, eventYaw, eventPitch);
    }

    private static void requireTick(long value, String name) {
        if (value < 0L || value > MAX_TICK) {
            throw new IllegalArgumentException(name + " out of range");
        }
    }

    private static void requireAngle(float value, float limit, String name) {
        if (!Float.isFinite(value) || Math.abs(value) > limit) {
            throw new IllegalArgumentException(name + " out of range");
        }
    }

    /**
     * Lifecycle stage of one action. Declaration order is the wire order used by the codec.
     */
    public enum Stage {
        START,
        CANCEL,
        RELEASE
    }
}
