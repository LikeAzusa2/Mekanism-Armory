package dev.likeazusa2.mekanismarmory.common.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import java.util.UUID;

/**
 * Client-bound, finite Fire Control feedback: the recoil impulse and the applied aim correction of one successful shot.
 *
 * <p>This payload is purely cosmetic. It carries a bounded recoil impulse ({@code 0..1}) and the applied aim correction in
 * degrees, and it never carries a camera rotation, a target or a direction. The client may use it to drive the existing
 * recoil renderer ({@code GunClientState.recoilFor} / {@code SniperShotEffects.recoil}) but must never apply it as a camera
 * or ordinary aim correction. Every value is clamped to a finite range before it is written, so a malformed producer can
 * never poison the client with a non-finite impulse.
 */
public record OmegaAbilityFeedbackPayload(int shooterId, UUID shot, float recoilImpulse, float aimDegrees, long gameTime)
      implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<OmegaAbilityFeedbackPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "omega_ability_feedback"));

    public static final StreamCodec<FriendlyByteBuf, OmegaAbilityFeedbackPayload> STREAM_CODEC = StreamCodec.of(
          OmegaAbilityFeedbackPayload::encode, OmegaAbilityFeedbackPayload::decode);

    public OmegaAbilityFeedbackPayload {
        java.util.Objects.requireNonNull(shot, "shot");
        recoilImpulse = clampFinite(recoilImpulse, 0.0F, 1.0F);
        aimDegrees = clampFinite(aimDegrees, 0.0F, 360.0F);
    }

    /** Rifle shot sequences and entity UUIDs use disjoint namespaces. */
    public static UUID rifleShot(long sequence) {
        return new UUID(0L, sequence);
    }

    @Override
    public CustomPacketPayload.Type<OmegaAbilityFeedbackPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, OmegaAbilityFeedbackPayload payload) {
        buffer.writeVarInt(payload.shooterId);
        buffer.writeUUID(payload.shot);
        buffer.writeFloat(payload.recoilImpulse);
        buffer.writeFloat(payload.aimDegrees);
        buffer.writeVarLong(payload.gameTime);
    }

    private static OmegaAbilityFeedbackPayload decode(FriendlyByteBuf buffer) {
        return new OmegaAbilityFeedbackPayload(buffer.readVarInt(), buffer.readUUID(), buffer.readFloat(), buffer.readFloat(),
              buffer.readVarLong());
    }

    private static float clampFinite(float value, float min, float max) {
        if (!Float.isFinite(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
