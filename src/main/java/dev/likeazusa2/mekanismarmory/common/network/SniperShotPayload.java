package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperShotSpec;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

/** One paid server release. Visuals survive a projectile that hits before its first tracking packet. */
public record SniperShotPayload(UUID shot, int shooterId, UUID shooter, SniperAmmoType ammo, long gameTime,
                                Vec3 origin, Vec3 endpoint, Vec3 velocity) implements CustomPacketPayload {
    public static final Type<SniperShotPayload> TYPE = new Type<>(MekanismArmory.id("sniper_shot"));
    public static final StreamCodec<FriendlyByteBuf, SniperShotPayload> STREAM_CODEC = StreamCodec.of(
          SniperShotPayload::encode, SniperShotPayload::decode);

    public SniperShotPayload {
        if (shot == null || shooterId < 0 || shooter == null || ammo == null || gameTime < 0
              || !coordinate(origin) || !coordinate(endpoint) || !finite(velocity)
              || velocity.lengthSqr() < 1E-8 || velocity.length() > SniperShotSpec.SPEED + 1E-6
              || origin.distanceTo(endpoint) > SniperShotSpec.RANGE + 1E-4) {
            throw new IllegalArgumentException("Invalid sniper flight feedback");
        }
    }

    public static boolean finite(Vec3 p) {
        return p != null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }
    public static boolean coordinate(Vec3 p) {
        return finite(p) && Math.abs(p.x) <= 30_000_000 && Math.abs(p.y) <= 30_000_000 && Math.abs(p.z) <= 30_000_000;
    }
    static void vector(FriendlyByteBuf b, Vec3 p) { b.writeDouble(p.x); b.writeDouble(p.y); b.writeDouble(p.z); }
    static Vec3 vector(FriendlyByteBuf b) { return new Vec3(b.readDouble(), b.readDouble(), b.readDouble()); }
    static SniperAmmoType ammo(FriendlyByteBuf b) {
        int ordinal = b.readUnsignedByte();
        if (ordinal >= SniperAmmoType.values().length) throw new IllegalArgumentException("Unknown sniper feedback ammunition");
        return SniperAmmoType.values()[ordinal];
    }
    @Override public Type<SniperShotPayload> type() { return TYPE; }
    private static void encode(FriendlyByteBuf b, SniperShotPayload p) {
        b.writeUUID(p.shot); b.writeVarInt(p.shooterId); b.writeUUID(p.shooter); b.writeByte(p.ammo.ordinal());
        b.writeVarLong(p.gameTime); vector(b, p.origin); vector(b, p.endpoint); vector(b, p.velocity);
    }
    private static SniperShotPayload decode(FriendlyByteBuf b) {
        return new SniperShotPayload(b.readUUID(), b.readVarInt(), b.readUUID(), ammo(b), b.readVarLong(),
              vector(b), vector(b), vector(b));
    }
}
