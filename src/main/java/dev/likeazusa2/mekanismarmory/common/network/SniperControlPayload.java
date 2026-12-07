package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Intent only: the client never supplies elapsed time, shot parameters, identity, targets, or aim. */
public record SniperControlPayload(Action action) implements CustomPacketPayload {
    public static final Type<SniperControlPayload> TYPE = new Type<>(MekanismArmory.id("sniper_control"));
    public static final StreamCodec<FriendlyByteBuf, SniperControlPayload> STREAM_CODEC = StreamCodec.of(
          (buffer, payload) -> buffer.writeByte(payload.action.ordinal()), buffer -> {
              int id = buffer.readUnsignedByte();
              if (id >= Action.values().length) throw new IllegalArgumentException("Unknown sniper intent: " + id);
              return new SniperControlPayload(Action.values()[id]);
          });

    public SniperControlPayload {
        if (action == null) throw new IllegalArgumentException("Missing sniper intent");
    }

    @Override
    public Type<SniperControlPayload> type() { return TYPE; }

    public enum Action { CHARGE_DOWN, CHARGE_RELEASE, CANCEL, RELOAD, LOAD_STARPIERCER, LOAD_NULLPOINT }
}
