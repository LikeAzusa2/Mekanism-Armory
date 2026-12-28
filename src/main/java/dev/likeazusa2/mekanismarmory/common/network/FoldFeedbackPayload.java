package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** One owner-only response to a fold intent. Zero indicates a refusal without cooldown. */
public record FoldFeedbackPayload(long readyAt) implements CustomPacketPayload {
    public static final Type<FoldFeedbackPayload> TYPE = new Type<>(MekanismArmory.id("fold_feedback"));
    public static final StreamCodec<ByteBuf, FoldFeedbackPayload> STREAM_CODEC =
          ByteBufCodecs.VAR_LONG.map(FoldFeedbackPayload::new, FoldFeedbackPayload::readyAt);

    @Override
    public Type<FoldFeedbackPayload> type() {
        return TYPE;
    }
}
