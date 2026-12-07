package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Authoritative contact, sent once even when the fast projectile lives for less than a client frame. */
public record GunImpactPayload(long shotId, UUID shooterUuid, GunMode mode, long gameTime, double x, double y, double z,
                               double normalX, double normalY, double normalZ, int material, int targetId, boolean accepted,
                               float radius) implements CustomPacketPayload {
    public static final Type<GunImpactPayload> TYPE = new Type<>(MekanismArmory.id("gun_impact"));
    public static final StreamCodec<FriendlyByteBuf, GunImpactPayload> STREAM_CODEC = StreamCodec.of(
          GunImpactPayload::encode, GunImpactPayload::decode);

    public GunImpactPayload {
        if (shotId < 0 || shooterUuid == null || mode == null || gameTime < 0 || material < 0 || material > 5 || targetId < -1
              || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
              || Math.abs(x) > 30_000_000 || Math.abs(y) > 30_000_000 || Math.abs(z) > 30_000_000
              || !Double.isFinite(normalX) || !Double.isFinite(normalY) || !Double.isFinite(normalZ)
              || normalX * normalX + normalY * normalY + normalZ * normalZ > 1.001
              || !Float.isFinite(radius) || radius < 0 || radius > 16) {
            throw new IllegalArgumentException("invalid rifle impact snapshot");
        }
    }

    @Override public Type<GunImpactPayload> type() { return TYPE; }

    private static void encode(FriendlyByteBuf b, GunImpactPayload p) {
        b.writeVarLong(p.shotId); b.writeUUID(p.shooterUuid); b.writeByte(p.mode.ordinal()); b.writeVarLong(p.gameTime);
        b.writeDouble(p.x); b.writeDouble(p.y); b.writeDouble(p.z);
        b.writeFloat((float) p.normalX); b.writeFloat((float) p.normalY); b.writeFloat((float) p.normalZ);
        b.writeByte(p.material); b.writeVarInt(p.targetId); b.writeBoolean(p.accepted); b.writeFloat(p.radius);
    }

    private static GunImpactPayload decode(FriendlyByteBuf b) {
        long id = b.readVarLong(); UUID shooter = b.readUUID(); int mode = b.readUnsignedByte();
        if (mode >= GunMode.values().length) throw new IllegalArgumentException("unknown rifle mode");
        return new GunImpactPayload(id, shooter, GunMode.values()[mode], b.readVarLong(), b.readDouble(), b.readDouble(),
              b.readDouble(), b.readFloat(), b.readFloat(), b.readFloat(), b.readUnsignedByte(), b.readVarInt(),
              b.readBoolean(), b.readFloat());
    }
}
