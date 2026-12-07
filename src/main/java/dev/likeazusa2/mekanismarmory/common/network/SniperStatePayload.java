package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperShotSpec;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Server-clocked snapshot. A failure repeats the live phase and its original start, never a new action. */
public record SniperStatePayload(int playerId, UUID playerUuid, UUID weaponId, long sequence, SniperPhase phase,
                                long serverTick, long phaseStartTick, int durationTicks, int chargeTicks,
                                String failureKey, int plannedRounds, SniperAmmoType ammoType) implements CustomPacketPayload {
    public static final String NO_FAILURE = "";
    public static final Type<SniperStatePayload> TYPE = new Type<>(MekanismArmory.id("sniper_state"));
    public static final StreamCodec<FriendlyByteBuf, SniperStatePayload> STREAM_CODEC = StreamCodec.of(
          SniperStatePayload::encode, SniperStatePayload::decode);

    public SniperStatePayload {
        if (playerId < 0 || playerUuid == null || weaponId == null || phase == null || sequence < 0
              || serverTick < 0 || phaseStartTick < 0 || phaseStartTick > serverTick || durationTicks < 0
              || durationTicks > 128 || chargeTicks < 0 || chargeTicks > SniperShotSpec.CHARGE_TICKS
              || plannedRounds < 0 || plannedRounds > 5 || ammoType == null
              || failureKey == null || failureKey.length() > 256
              || !failureKey.isEmpty() && !failureKey.matches("[a-z0-9_/-]+(?:[.][a-z0-9_/-]+)*")) {
            throw new IllegalArgumentException("Invalid authoritative sniper snapshot");
        }
    }

    public SniperStatePayload(int playerId, UUID playerUuid, UUID weaponId, long sequence, SniperPhase phase,
          long serverTick, long phaseStartTick, int durationTicks, int chargeTicks, String failureKey) {
        this(playerId, playerUuid, weaponId, sequence, phase, serverTick, phaseStartTick, durationTicks, chargeTicks,
              failureKey, 0, SniperAmmoType.STARPIERCER);
    }

    public boolean hasFailure() { return !failureKey.isEmpty(); }

    @Override
    public Type<SniperStatePayload> type() { return TYPE; }

    private static void encode(FriendlyByteBuf buffer, SniperStatePayload value) {
        buffer.writeVarInt(value.playerId);
        buffer.writeUUID(value.playerUuid);
        buffer.writeUUID(value.weaponId);
        buffer.writeVarLong(value.sequence);
        buffer.writeByte(value.phase.ordinal());
        buffer.writeVarLong(value.serverTick);
        buffer.writeVarLong(value.phaseStartTick);
        buffer.writeVarInt(value.durationTicks);
        buffer.writeVarInt(value.chargeTicks);
        buffer.writeUtf(value.failureKey, 256);
        buffer.writeVarInt(value.plannedRounds);
        buffer.writeByte(value.ammoType.ordinal());
    }

    private static SniperStatePayload decode(FriendlyByteBuf buffer) {
        int playerId = buffer.readVarInt();
        UUID playerUuid = buffer.readUUID();
        UUID weaponId = buffer.readUUID();
        long sequence = buffer.readVarLong();
        int phase = buffer.readUnsignedByte();
        if (phase >= SniperPhase.values().length) throw new IllegalArgumentException("Unknown sniper phase: " + phase);
        long serverTick = buffer.readVarLong(), startTick = buffer.readVarLong();
        int duration = buffer.readVarInt(), charge = buffer.readVarInt();
        String failure = buffer.readUtf(256);
        int rounds = buffer.readVarInt(), ammo = buffer.readUnsignedByte();
        if (ammo >= SniperAmmoType.values().length) throw new IllegalArgumentException("Unknown sniper ammo identity");
        return new SniperStatePayload(playerId, playerUuid, weaponId, sequence, SniperPhase.values()[phase],
              serverTick, startTick, duration, charge, failure, rounds, SniperAmmoType.values()[ammo]);
    }
}
