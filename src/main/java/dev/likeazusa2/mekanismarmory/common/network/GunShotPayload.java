package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-bound snapshot of one <em>accepted</em> rifle shot, used only for observer recoil and world effects.
 *
 * <p>It is emitted exactly once per server-accepted shot, after the server has already validated and committed the shot.
 * The client never derives a hit, a damage value or a resource change from it: it only spawns a short-lived beam/tracer
 * and a recoil impulse for the shooter. The segment endpoints ({@code from} → {@code to}) are the real server-side
 * endpoints, already wall-clipped before sending, so the client cannot draw a beam through a wall.
 *
 * <p>{@code shooterId}/{@code shooterUuid} identify the exact shooter for recoil; {@code mode} selects the visual family.
 * Every field is validated at construction so a malformed packet cannot be turned into a rendered effect.
 */
public record GunShotPayload(int shooterId, UUID shooterUuid, GunMode mode,
                             double fromX, double fromY, double fromZ,
                             double toX, double toY, double toZ, long shotId, long gameTime,
                             double velocityX, double velocityY, double velocityZ, double range, int projectileId) implements CustomPacketPayload {

    public GunShotPayload(int shooterId, UUID shooterUuid, GunMode mode, double fromX, double fromY, double fromZ,
          double toX, double toY, double toZ) {
        this(shooterId, shooterUuid, mode, fromX, fromY, fromZ, toX, toY, toZ, 0, 0, 0, 0, 0, 96, -1);
    }

    private static final double MAX_WORLD_COORDINATE = 30_000_000.0D;

    public static final CustomPacketPayload.Type<GunShotPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "gun_shot"));

    public static final StreamCodec<FriendlyByteBuf, GunShotPayload> STREAM_CODEC = StreamCodec.of(
          GunShotPayload::encode, GunShotPayload::decode);

    public GunShotPayload {
        if (shooterId < 0) {
            throw new IllegalArgumentException("shooterId must be non-negative");
        }
        if (shooterUuid == null) {
            throw new IllegalArgumentException("shooterUuid must not be null");
        }
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        requireCoordinate(fromX, "fromX");
        requireCoordinate(fromY, "fromY");
        requireCoordinate(fromZ, "fromZ");
        requireCoordinate(toX, "toX");
        requireCoordinate(toY, "toY");
        requireCoordinate(toZ, "toZ");
        if (shotId < 0 || gameTime < 0 || projectileId < -1 || !Double.isFinite(range) || range <= 0 || range > 128
              || !Double.isFinite(velocityX) || !Double.isFinite(velocityY) || !Double.isFinite(velocityZ)
              || velocityX * velocityX + velocityY * velocityY + velocityZ * velocityZ > 64 * 64) {
            throw new IllegalArgumentException("invalid shot flight snapshot");
        }
    }

    @Override
    public CustomPacketPayload.Type<GunShotPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, GunShotPayload payload) {
        buffer.writeVarInt(payload.shooterId);
        buffer.writeUUID(payload.shooterUuid);
        buffer.writeByte(payload.mode.ordinal());
        buffer.writeDouble(payload.fromX);
        buffer.writeDouble(payload.fromY);
        buffer.writeDouble(payload.fromZ);
        buffer.writeDouble(payload.toX);
        buffer.writeDouble(payload.toY);
        buffer.writeDouble(payload.toZ);
        buffer.writeVarLong(payload.shotId);
        buffer.writeVarLong(payload.gameTime);
        buffer.writeDouble(payload.velocityX);
        buffer.writeDouble(payload.velocityY);
        buffer.writeDouble(payload.velocityZ);
        buffer.writeDouble(payload.range);
        buffer.writeVarInt(payload.projectileId);
    }

    private static GunShotPayload decode(FriendlyByteBuf buffer) {
        int shooterId = buffer.readVarInt();
        UUID shooterUuid = buffer.readUUID();
        int modeOrdinal = buffer.readUnsignedByte();
        GunMode[] modes = GunMode.values();
        if (modeOrdinal < 0 || modeOrdinal >= modes.length) {
            throw new IllegalArgumentException("Unknown gun mode " + modeOrdinal);
        }
        double fromX = buffer.readDouble();
        double fromY = buffer.readDouble();
        double fromZ = buffer.readDouble();
        double toX = buffer.readDouble();
        double toY = buffer.readDouble();
        double toZ = buffer.readDouble();
        return new GunShotPayload(shooterId, shooterUuid, modes[modeOrdinal], fromX, fromY, fromZ, toX, toY, toZ,
              buffer.readVarLong(), buffer.readVarLong(), buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
              buffer.readDouble(), buffer.readVarInt());
    }

    private static void requireCoordinate(double value, String name) {
        if (!Double.isFinite(value) || Math.abs(value) > MAX_WORLD_COORDINATE) {
            throw new IllegalArgumentException(name + " out of range");
        }
    }
}
