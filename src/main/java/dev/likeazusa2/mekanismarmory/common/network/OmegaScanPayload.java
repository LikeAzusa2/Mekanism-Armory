package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.common.omega.ability.OmegaAbilityTarget;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-bound Tactical Analysis scan result: a bounded, ordered list of real targets.
 *
 * <p>Each entry carries only values the server read from the live entity at scan time: the entity id, the current health,
 * the current armor value and the eye-to-hitbox distance. No client-chosen target, direction or coordinate is ever sent. The
 * list is bounded to {@value #MAX_TARGETS} entries and every float is clamped to a finite range, so a malformed producer can
 * never poison the HUD. The client state that consumes this payload is purely a display accessor; the native HUD renderer is
 * a separate coordinator.
 */
public record OmegaScanPayload(List<Entry> targets, long gameTime) implements CustomPacketPayload {

    public static final int MAX_TARGETS = 16;

    public static final CustomPacketPayload.Type<OmegaScanPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "omega_scan"));

    public static final StreamCodec<FriendlyByteBuf, OmegaScanPayload> STREAM_CODEC = StreamCodec.of(
          OmegaScanPayload::encode, OmegaScanPayload::decode);

    public OmegaScanPayload {
        targets = targets == null ? List.of()
              : List.copyOf(targets.subList(0, Math.min(MAX_TARGETS, targets.size())));
    }

    @Override
    public CustomPacketPayload.Type<OmegaScanPayload> type() {
        return TYPE;
    }

    /**
     * Builds a payload from the server-side target records.
     *
     * @param targets  the scan targets, nearest first
     * @param gameTime the scan game time
     *
     * @return the payload
     */
    public static OmegaScanPayload of(List<OmegaAbilityTarget> targets, long gameTime) {
        List<Entry> entries = new ArrayList<>(targets.size());
        for (OmegaAbilityTarget target : targets) {
            entries.add(new Entry(target.id(), target.health(), target.armor(), target.distance()));
        }
        return new OmegaScanPayload(entries, gameTime);
    }

    private static void encode(FriendlyByteBuf buffer, OmegaScanPayload payload) {
        buffer.writeVarInt(payload.targets.size());
        for (Entry entry : payload.targets) {
            buffer.writeVarInt(entry.entityId());
            buffer.writeFloat(entry.health());
            buffer.writeVarInt(entry.armor());
            buffer.writeFloat((float) entry.distance());
        }
        buffer.writeVarLong(payload.gameTime);
    }

    private static OmegaScanPayload decode(FriendlyByteBuf buffer) {
        int size = buffer.readVarInt();
        if (size < 0 || size > MAX_TARGETS) {
            throw new IllegalArgumentException("Invalid omega scan size " + size);
        }
        List<Entry> entries = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            int entityId = buffer.readVarInt();
            float health = buffer.readFloat();
            int armor = buffer.readVarInt();
            float distance = buffer.readFloat();
            entries.add(new Entry(entityId, clampFinite(health, 0.0F, Float.MAX_VALUE), Math.max(0, armor),
                  clampFinite(distance, 0.0F, Float.MAX_VALUE)));
        }
        return new OmegaScanPayload(entries, buffer.readVarLong());
    }

    private static float clampFinite(float value, float min, float max) {
        if (!Float.isFinite(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    /**
     * One displayable scan target.
     *
     * @param entityId the entity id
     * @param health   the entity health at scan time
     * @param armor    the entity armor value at scan time
     * @param distance the eye-to-hitbox distance at scan time
     */
    public record Entry(int entityId, float health, int armor, double distance) {
    }
}
