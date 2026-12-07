package dev.likeazusa2.mekanismarmory.common.network;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** All three messages carry the identical immutable pre-death identity, clock, impulse and seed. */
public record DisintegrationPayload(Stage stage, ResourceLocation dimension, int entityId, UUID uuid,
                                    long sequence, long startTick, long seed, Vec3 origin, Vec3 direction)
        implements CustomPacketPayload {
    public enum Stage { PREPARE, COMMIT, CANCEL }

    public static final Type<DisintegrationPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath("mekanismarmory", "disintegration"));
    public static final StreamCodec<FriendlyByteBuf, DisintegrationPayload> STREAM_CODEC = StreamCodec.of(
            DisintegrationPayload::encode, DisintegrationPayload::decode);

    public DisintegrationPayload {
        Objects.requireNonNull(stage);
        Objects.requireNonNull(dimension);
        Objects.requireNonNull(uuid);
        if (entityId < 0 || sequence <= 0 || startTick < 0) throw new IllegalArgumentException("Invalid visual identity");
        if (!finite(origin) || Math.abs(origin.x) > 30_000_000 || Math.abs(origin.y) > 30_000_000
                || Math.abs(origin.z) > 30_000_000) throw new IllegalArgumentException("Invalid visual origin");
        if (!finite(direction) || direction.lengthSqr() < 1.0e-8 || direction.lengthSqr() > 1.001) {
            throw new IllegalArgumentException("Visual direction must be a bounded nonzero vector");
        }
    }

    public DisintegrationPayload withStage(Stage next) {
        return new DisintegrationPayload(next, dimension, entityId, uuid, sequence, startTick, seed, origin, direction);
    }

    public boolean sameEffect(DisintegrationPayload other) {
        return other != null && withStage(Stage.PREPARE).equals(other.withStage(Stage.PREPARE));
    }

    public static boolean finite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    @Override
    public Type<DisintegrationPayload> type() { return TYPE; }

    private static void encode(FriendlyByteBuf b, DisintegrationPayload p) {
        b.writeEnum(p.stage);
        b.writeResourceLocation(p.dimension);
        b.writeVarInt(p.entityId);
        b.writeUUID(p.uuid);
        b.writeVarLong(p.sequence);
        b.writeVarLong(p.startTick);
        b.writeLong(p.seed);
        b.writeDouble(p.origin.x); b.writeDouble(p.origin.y); b.writeDouble(p.origin.z);
        b.writeDouble(p.direction.x); b.writeDouble(p.direction.y); b.writeDouble(p.direction.z);
    }

    private static DisintegrationPayload decode(FriendlyByteBuf b) {
        return new DisintegrationPayload(b.readEnum(Stage.class), b.readResourceLocation(), b.readVarInt(),
                b.readUUID(), b.readVarLong(), b.readVarLong(), b.readLong(),
                new Vec3(b.readDouble(), b.readDouble(), b.readDouble()),
                new Vec3(b.readDouble(), b.readDouble(), b.readDouble()));
    }
}
