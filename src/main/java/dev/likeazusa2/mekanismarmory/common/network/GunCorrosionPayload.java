package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Transient status for rendering only; an id/UUID pair prevents entity-id reuse from coating a different mob. */
public record GunCorrosionPayload(int targetId, UUID targetUuid, int remainingTicks, int armorReduction, int burnDps)
      implements CustomPacketPayload {
    public static final Type<GunCorrosionPayload> TYPE = new Type<>(MekanismArmory.id("gun_corrosion"));
    public static final StreamCodec<FriendlyByteBuf, GunCorrosionPayload> STREAM_CODEC = StreamCodec.of(
          GunCorrosionPayload::encode, GunCorrosionPayload::decode);

    public GunCorrosionPayload {
        if (targetId < 0 || targetUuid == null || remainingTicks < 0 || remainingTicks > 60 || armorReduction < 0
              || armorReduction > 6 || burnDps < 0 || burnDps > 4) {
            throw new IllegalArgumentException("invalid rifle corrosion snapshot");
        }
    }
    @Override public Type<GunCorrosionPayload> type() { return TYPE; }
    private static void encode(FriendlyByteBuf b, GunCorrosionPayload p) {
        b.writeVarInt(p.targetId); b.writeUUID(p.targetUuid); b.writeByte(p.remainingTicks);
        b.writeByte(p.armorReduction); b.writeByte(p.burnDps);
    }
    private static GunCorrosionPayload decode(FriendlyByteBuf b) {
        return new GunCorrosionPayload(b.readVarInt(), b.readUUID(), b.readUnsignedByte(), b.readUnsignedByte(), b.readUnsignedByte());
    }
}
