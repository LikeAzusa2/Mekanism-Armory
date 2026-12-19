package dev.likeazusa2.mekanismarmory.common.network;

import java.util.UUID;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-bound reload state of one shooter, plus an optional authoritative failure message.
 *
 * <p>The reload state ({@code reloading}, {@code remainingTicks}) drives the third-person reload animation and the HUD
 * progress. It is sent to the shooter and to every player tracking them so observers see the reload animation.
 *
 * <p>An authoritative failure is a <em>separate</em> field, {@code failureKey}, with the explicit sentinel of the empty
 * string meaning "no failure". A failure-only message is therefore distinguishable from a reload-state message and can
 * never accidentally clear or restart the authoritative reload state: the client applies the reload fields only when a
 * reload-state message is intended, and applies the failure independently. A non-empty failure key must be a valid
 * translation key (lower-case resource-path characters and dots), so a malformed key cannot be used to inject text.
 *
 * <p>{@code remainingTicks} is validated to the sane reload window {@code [0, MAX_RELOAD_TICKS]}; anything else is
 * rejected by the constructor and the decoder.
 */
public record GunReloadPayload(int shooterId, UUID shooterUuid, boolean reloading, int remainingTicks,
                               String failureKey, int totalTicks, LoadingKind kind, int plannedRounds, GunMode mode,
                               int replacementCapacity) implements CustomPacketPayload {

    /** Includes the 136-tick HC loose load and the 156-tick HC fill-and-swap. */
    public static final int MAX_RELOAD_TICKS = 200;
    /** Explicit sentinel: no authoritative failure is carried by this message. */
    public static final String NO_FAILURE = "";
    /** No magazine destination (idle, failures and canister reloads). */
    public static final int NO_MAGAZINE = 0;

    /** Shared exact midpoint rule for the old withdrawn shell and the quoted destination shell. */
    public static int renderedMagazineCapacity(int loadedCapacity, int replacementCapacity, float trajectoryProgress) {
        return replacementCapacity != NO_MAGAZINE && trajectoryProgress >= .5F ? replacementCapacity : loadedCapacity;
    }

    public static final CustomPacketPayload.Type<GunReloadPayload> TYPE = new CustomPacketPayload.Type<>(
          ResourceLocation.fromNamespaceAndPath("mekanismarmory", "gun_reload"));

    public static final StreamCodec<FriendlyByteBuf, GunReloadPayload> STREAM_CODEC = StreamCodec.of(
          GunReloadPayload::encode, GunReloadPayload::decode);

    public GunReloadPayload {
        if (replacementCapacity != NO_MAGAZINE
              && replacementCapacity != dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem.CAPACITY
              && replacementCapacity != dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem.HIGH_CAPACITY) {
            throw new IllegalArgumentException("Unknown replacement magazine capacity");
        }
        if (totalTicks < 0 || totalTicks > MAX_RELOAD_TICKS || remainingTicks > totalTicks || kind == null
              || plannedRounds < 0 || plannedRounds > 64 || mode == null) throw new IllegalArgumentException("Invalid reload quote");
        if (shooterId < 0) {
            throw new IllegalArgumentException("shooterId must be non-negative");
        }
        if (shooterUuid == null) {
            throw new IllegalArgumentException("shooterUuid must not be null");
        }
        if (remainingTicks < 0 || remainingTicks > MAX_RELOAD_TICKS) {
            throw new IllegalArgumentException("remainingTicks out of range: " + remainingTicks);
        }
        if (failureKey == null) {
            throw new IllegalArgumentException("failureKey must not be null (use NO_FAILURE)");
        }
        if (replacementCapacity != NO_MAGAZINE && (!reloading || !failureKey.isEmpty()
              || dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType.forMode(mode) == null || kind == LoadingKind.NONE
              || plannedRounds > replacementCapacity)) {
            throw new IllegalArgumentException("Magazine destination requires a valid kinetic reload quote");
        }
        if (!NO_FAILURE.equals(failureKey) && !validTranslationKey(failureKey)) {
            throw new IllegalArgumentException("failureKey is not a valid translation key: " + failureKey);
        }
    }

    public GunReloadPayload(int shooterId, UUID shooterUuid, boolean reloading, int remainingTicks, String failureKey,
          int totalTicks, LoadingKind kind, int plannedRounds, GunMode mode) {
        this(shooterId, shooterUuid, reloading, remainingTicks, failureKey, totalTicks, kind, plannedRounds, mode, NO_MAGAZINE);
    }

    public GunReloadPayload(int shooterId, UUID shooterUuid, boolean reloading, int remainingTicks, String failureKey) {
        this(shooterId, shooterUuid, reloading, remainingTicks, failureKey, remainingTicks,
              reloading ? LoadingKind.SWAP : LoadingKind.NONE, 0, GunMode.LASER);
    }

    /**
     * Reload-state message with no failure attached.
     *
     * @param shooterId     entity id of the shooter
     * @param shooterUuid   UUID of the shooter
     * @param reloading     whether a reload is currently in progress
     * @param remainingTicks remaining reload ticks, {@code 0} when not reloading
     */
    public GunReloadPayload(int shooterId, UUID shooterUuid, boolean reloading, int remainingTicks) {
        this(shooterId, shooterUuid, reloading, remainingTicks, NO_FAILURE);
    }

    /**
     * Failure-only message. It carries no reload-state change: {@code reloading} is {@code false} and
     * {@code remainingTicks} is {@code 0}, but the client must treat a non-empty {@code failureKey} as an independent HUD
     * error and must not reset its own authoritative reload state from it.
     *
     * @param shooterId   entity id of the shooter
     * @param shooterUuid UUID of the shooter
     * @param failureKey  translation key of the authoritative failure
     */
    public static GunReloadPayload failure(int shooterId, UUID shooterUuid, String failureKey) {
        if (failureKey == null || failureKey.isEmpty()) {
            throw new IllegalArgumentException("failureKey must be a non-empty translation key");
        }
        return new GunReloadPayload(shooterId, shooterUuid, false, 0, failureKey);
    }

    /** {@return whether this message carries an authoritative failure} */
    public boolean hasFailure() {
        return !NO_FAILURE.equals(failureKey);
    }

    @Override
    public CustomPacketPayload.Type<GunReloadPayload> type() {
        return TYPE;
    }

    private static void encode(FriendlyByteBuf buffer, GunReloadPayload payload) {
        buffer.writeVarInt(payload.shooterId);
        buffer.writeUUID(payload.shooterUuid);
        buffer.writeBoolean(payload.reloading);
        buffer.writeVarInt(payload.remainingTicks);
        buffer.writeUtf(payload.failureKey, 256);
        buffer.writeVarInt(payload.totalTicks);
        buffer.writeByte(payload.kind.ordinal());
        buffer.writeVarInt(payload.plannedRounds);
        buffer.writeByte(payload.mode.ordinal());
        buffer.writeVarInt(payload.replacementCapacity);
    }

    private static GunReloadPayload decode(FriendlyByteBuf buffer) {
        int shooterId = buffer.readVarInt();
        UUID shooterUuid = buffer.readUUID();
        boolean reloading = buffer.readBoolean();
        int remainingTicks = buffer.readVarInt();
        String failureKey = buffer.readUtf(256);
        int total = buffer.readVarInt(), kind = buffer.readUnsignedByte(), rounds = buffer.readVarInt(), mode = buffer.readUnsignedByte();
        if (kind >= LoadingKind.values().length || mode >= GunMode.values().length) throw new IllegalArgumentException("Unknown reload kind/mode");
        return new GunReloadPayload(shooterId, shooterUuid, reloading, remainingTicks, failureKey, total, LoadingKind.values()[kind], rounds, GunMode.values()[mode], buffer.readVarInt());
    }

    /**
     * A translation key of the form {@code namespace.path} or {@code path}: lower-case letters, digits, {@code _}, {@code -},
     * {@code .} and {@code /}, at least one character, no leading or trailing dot. This rejects empty strings, whitespace,
     * control characters and anything that is not a plausible key.
     */
    private static boolean validTranslationKey(String key) {
        if (key.isEmpty() || key.length() > 256) {
            return false;
        }
        if (key.charAt(0) == '.' || key.charAt(key.length() - 1) == '.') {
            return false;
        }
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                  || c == '_' || c == '-' || c == '.' || c == '/';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }
}
