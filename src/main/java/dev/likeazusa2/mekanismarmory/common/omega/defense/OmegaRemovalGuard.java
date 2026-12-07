package dev.likeazusa2.mekanismarmory.common.omega.defense;

import java.util.ArrayDeque;
import java.util.Deque;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** Call-stack scopes for native removal, section moves and visibility changes; never a timed immunity. */
public final class OmegaRemovalGuard {
    private static final ThreadLocal<Deque<Object>> ALLOWED = ThreadLocal.withInitial(ArrayDeque::new);

    private OmegaRemovalGuard() {}

    public static boolean allowed(Entity entity) {
        return ALLOWED.get().contains(entity);
    }

    public static boolean veto(Entity entity, Entity.RemovalReason reason) {
        return OmegaIntegrity.destructive(reason) && !allowed(entity) && entity instanceof LivingEntity living
              && OmegaIntegrity.preventRemoval(living);
    }

    /** Direct manager/index removal, which has no reason parameter, is destructive unless a native scope owns it. */
    public static boolean vetoIndex(Object entity) {
        return entity instanceof Entity real && !allowed(real) && veto(real, Entity.RemovalReason.DISCARDED);
    }

    public static Scope allow(Entity entity, boolean terminal) {
        if (terminal && entity instanceof LivingEntity living) OmegaIntegrity.acceptedRemoval(living);
        ALLOWED.get().push(entity);
        return new Scope(entity);
    }

    public static final class Scope implements AutoCloseable {
        private final Object key;
        private boolean closed;
        private Scope(Object key) { this.key = key; }
        @Override public void close() {
            if (closed) return;
            closed = true;
            Deque<Object> stack = ALLOWED.get();
            if (stack.peek() == key) stack.pop(); else stack.removeFirstOccurrence(key);
            if (stack.isEmpty()) ALLOWED.remove();
        }
    }
}
