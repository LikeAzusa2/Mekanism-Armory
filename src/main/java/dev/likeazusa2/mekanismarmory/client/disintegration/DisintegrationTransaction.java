package dev.likeazusa2.mekanismarmory.client.disintegration;

import dev.likeazusa2.mekanismarmory.common.network.DisintegrationPayload;
import java.util.UUID;

/** Pure exact-instance protocol gate shared by capture, rendering, tombstones and deterministic tests. */
public final class DisintegrationTransaction {
    public enum State { PREPARED, COMMITTED, CANCELLED }
    private final Object world, source;
    private final DisintegrationPayload prepare;
    private State state = State.PREPARED;
    private boolean captured;

    public DisintegrationTransaction(Object world, Object source, DisintegrationPayload prepare) {
        if (world == null || source == null || prepare.stage() != DisintegrationPayload.Stage.PREPARE) {
            throw new IllegalArgumentException("A visual transaction requires PREPARE and exact world/source instances");
        }
        this.world = world; this.source = source; this.prepare = prepare;
    }

    public void captured(boolean success) { if (state == State.PREPARED) captured = success; }

    /** Terminal messages are immutable/idempotent and cannot consume another effect's captured geometry. */
    public boolean apply(Object currentWorld, Object currentSource, DisintegrationPayload packet) {
        if (currentWorld != world || currentSource != source || state != State.PREPARED
                || !prepare.sameEffect(packet) || packet.stage() == DisintegrationPayload.Stage.PREPARE) return false;
        state = packet.stage() == DisintegrationPayload.Stage.COMMIT ? State.COMMITTED : State.CANCELLED;
        return true;
    }

    public boolean hides(Object currentWorld, Object currentSource, UUID uuid, int entityId) {
        return state == State.COMMITTED && captured && currentWorld == world && currentSource == source
                && prepare.uuid().equals(uuid) && prepare.entityId() == entityId;
    }

    public State state() { return state; }
    public DisintegrationPayload identity() { return prepare; }

    /** A committed long death retains only its hide marker after vertex expiry; revivals always release it. */
    public static boolean keepTombstone(boolean removed, boolean alive, boolean observedDeath, long age) {
        return !removed && (!alive || !observedDeath && age <= 200);
    }
}
