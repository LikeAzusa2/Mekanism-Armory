package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

/** Contact is authoritative; accepted means actual native hurt/death, never a client prediction. */
public record SniperImpactPayload(UUID shot, UUID shooter, SniperAmmoType ammo, long gameTime, int index,
                                  Vec3 point, Vec3 normal, int material, int targetId,
                                  boolean accepted, boolean terminal) implements CustomPacketPayload {
    public static final Type<SniperImpactPayload> TYPE = new Type<>(MekanismArmory.id("sniper_impact"));
    public static final StreamCodec<FriendlyByteBuf, SniperImpactPayload> STREAM_CODEC = StreamCodec.of(
          SniperImpactPayload::encode, SniperImpactPayload::decode);
    public SniperImpactPayload {
        if (shot == null || shooter == null || ammo == null || gameTime < 0 || index < 0 || index > 3
              || !SniperShotPayload.coordinate(point) || !SniperShotPayload.finite(normal)
              || normal.lengthSqr() < .99 || normal.lengthSqr() > 1.01 || material < 0 || material > 6 || targetId < -1) {
            throw new IllegalArgumentException("Invalid sniper impact feedback");
        }
    }
    @Override public Type<SniperImpactPayload> type() { return TYPE; }
    private static void encode(FriendlyByteBuf b, SniperImpactPayload p) {
        b.writeUUID(p.shot); b.writeUUID(p.shooter); b.writeByte(p.ammo.ordinal()); b.writeVarLong(p.gameTime);
        b.writeByte(p.index); SniperShotPayload.vector(b, p.point); SniperShotPayload.vector(b, p.normal);
        b.writeByte(p.material); b.writeVarInt(p.targetId); b.writeBoolean(p.accepted); b.writeBoolean(p.terminal);
    }
    private static SniperImpactPayload decode(FriendlyByteBuf b) {
        return new SniperImpactPayload(b.readUUID(), b.readUUID(), SniperShotPayload.ammo(b), b.readVarLong(),
              b.readUnsignedByte(), SniperShotPayload.vector(b), SniperShotPayload.vector(b), b.readUnsignedByte(),
              b.readVarInt(), b.readBoolean(), b.readBoolean());
    }
}
