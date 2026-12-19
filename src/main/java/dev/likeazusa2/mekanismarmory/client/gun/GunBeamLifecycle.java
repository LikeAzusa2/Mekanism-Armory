package dev.likeazusa2.mekanismarmory.client.gun;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Bounded client-side lifecycle gate for accepted continuous beam announcements. */
public final class GunBeamLifecycle {
    private static final int MAX_SHOOTERS = 128;
    private static final Map<UUID, State> STATES = new LinkedHashMap<>();

    private GunBeamLifecycle() {
    }

    /** Opens a new local trigger generation for the exact shooter identity. */
    public static void beginLocal(UUID shooter) {
        if (shooter != null) {
            state(shooter).localStopped = false;
        }
    }

    /** Closes the local trigger generation and remembers the newest local shot watermark. */
    public static void stopLocal(UUID shooter) {
        if (shooter == null) {
            return;
        }
        State state = state(shooter);
        state.localStopped = true;
        state.stoppedThrough = Math.max(state.stoppedThrough, state.lastAcceptedShot);
    }

    /** Applies an authoritative observer stop watermark. */
    public static void stopAuthoritative(UUID shooter, long lastAcceptedShot) {
        if (shooter == null) {
            return;
        }
        State state = state(shooter);
        state.stoppedThrough = Math.max(state.stoppedThrough, lastAcceptedShot);
    }

    /** {@return whether an accepted shot may create or refresh a beam} */
    public static boolean accept(UUID shooter, long shotId, boolean local) {
        if (shooter == null) {
            return false;
        }
        State state = state(shooter);
        if (local && state.localStopped) {
            return false;
        }
        if (shotId > 0 && (shotId <= state.stoppedThrough || shotId <= state.lastAcceptedShot)) {
            return false;
        }
        state.lastAcceptedShot = Math.max(state.lastAcceptedShot, shotId);
        return true;
    }

    /** Removes all lifecycle state, used on world/disconnect cleanup. */
    public static void clear() {
        STATES.clear();
    }

    private static State state(UUID shooter) {
        State state = STATES.get(shooter);
        if (state != null) {
            return state;
        }
        if (STATES.size() >= MAX_SHOOTERS) {
            Iterator<UUID> iterator = STATES.keySet().iterator();
            if (iterator.hasNext()) {
                iterator.next();
                iterator.remove();
            }
        }
        state = new State();
        STATES.put(shooter, state);
        return state;
    }

    private static final class State {
        private long lastAcceptedShot = -1;
        private long stoppedThrough = -1;
        private boolean localStopped;
    }
}
