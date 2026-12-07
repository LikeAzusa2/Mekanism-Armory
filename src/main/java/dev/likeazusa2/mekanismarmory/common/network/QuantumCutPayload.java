package dev.likeazusa2.mekanismarmory.common.network;

import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-bound snapshot of one confirmed quantum cut.
 *
 * <p>The geometry is captured from the target before its native death. {@code x/y/z} is the world cut anchor on the
 * target's real pre-death box, {@code normalX/Y/Z} is the DG-style cut-plane normal, {@code directionX/Y/Z} is the actual
 * swipe direction used for that plane, and {@code width/height} describe the captured box. The record validates every field
 * so a malformed packet cannot be turned into a successful cut by the decoder.
 */
public record QuantumCutPayload(int entityId, UUID entityUuid, double x, double y, double z,
                                float normalX, float normalY, float normalZ,
                                float directionX, float directionY, float directionZ,
                                float width, float height, long startTick) implements CustomPacketPayload {

    private static final double MAX_WORLD_COORDINATE = 30_000_000.0D;
    private static final float MAX_VECTOR_LENGTH_SQUARED = 16.0F;
    private static final float MIN_VECTOR_LENGTH_SQUARED = 1.0E-8F;
    private static final float MAX_DIMENSION = 1_000_000.0F;
    private static final long MAX_TICK = 9_000_000_000_000_000_000L;

    public static final CustomPacketPayload.Type<QuantumCutPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "quantum_cut"));

    public static final StreamCodec<FriendlyByteBuf, QuantumCutPayload> STREAM_CODEC = StreamCodec.of(
          QuantumCutPayload::encode, QuantumCutPayload::decode);

    public QuantumCutPayload {
        if (entityId < 0) {
            throw new IllegalArgumentException("entityId must be non-negative");
        }
        if (entityUuid == null) {
            throw new IllegalArgumentException("entityUuid must not be null");
        }
        requireCoordinate(x, "x");
        requireCoordinate(y, "y");
        requireCoordinate(z, "z");
        requireVector(normalX, normalY, normalZ, "normal");
        requireVector(directionX, directionY, directionZ, "direction");
        requireDimension(width, "width");
        requireDimension(height, "height");
        if (startTick < 0L || startTick > MAX_TICK) {
            throw new IllegalArgumentException("startTick out of range");
        }
    }

    @Override
    public CustomPacketPayload.Type<QuantumCutPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, QuantumCutPayload payload) {
        buffer.writeVarInt(payload.entityId);
        buffer.writeUUID(payload.entityUuid);
        buffer.writeDouble(payload.x);
        buffer.writeDouble(payload.y);
        buffer.writeDouble(payload.z);
        buffer.writeFloat(payload.normalX);
        buffer.writeFloat(payload.normalY);
        buffer.writeFloat(payload.normalZ);
        buffer.writeFloat(payload.directionX);
        buffer.writeFloat(payload.directionY);
        buffer.writeFloat(payload.directionZ);
        buffer.writeFloat(payload.width);
        buffer.writeFloat(payload.height);
        buffer.writeVarLong(payload.startTick);
    }

    private static QuantumCutPayload decode(FriendlyByteBuf buffer) {
        int entityId = buffer.readVarInt();
        UUID entityUuid = buffer.readUUID();
        double x = buffer.readDouble();
        double y = buffer.readDouble();
        double z = buffer.readDouble();
        float normalX = buffer.readFloat();
        float normalY = buffer.readFloat();
        float normalZ = buffer.readFloat();
        float directionX = buffer.readFloat();
        float directionY = buffer.readFloat();
        float directionZ = buffer.readFloat();
        float width = buffer.readFloat();
        float height = buffer.readFloat();
        long startTick = buffer.readVarLong();
        return new QuantumCutPayload(entityId, entityUuid, x, y, z, normalX, normalY, normalZ,
              directionX, directionY, directionZ, width, height, startTick);
    }

    private static void requireCoordinate(double value, String name) {
        if (!Double.isFinite(value) || Math.abs(value) > MAX_WORLD_COORDINATE) {
            throw new IllegalArgumentException(name + " out of range");
        }
    }

    private static void requireVector(float x, float y, float z, String name) {
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
            throw new IllegalArgumentException(name + " is not finite");
        }
        float lengthSquared = x * x + y * y + z * z;
        if (!Float.isFinite(lengthSquared) || lengthSquared < MIN_VECTOR_LENGTH_SQUARED
              || lengthSquared > MAX_VECTOR_LENGTH_SQUARED) {
            throw new IllegalArgumentException(name + " is degenerate or not bounded");
        }
    }

    private static void requireDimension(float value, String name) {
        if (!Float.isFinite(value) || value <= 0.0F || value > MAX_DIMENSION) {
            throw new IllegalArgumentException(name + " out of range");
        }
    }
}
