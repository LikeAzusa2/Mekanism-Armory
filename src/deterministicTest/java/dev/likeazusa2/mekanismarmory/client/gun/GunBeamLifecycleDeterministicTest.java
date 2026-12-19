package dev.likeazusa2.mekanismarmory.client.gun;

import java.util.UUID;

/** Pure lifecycle checks for local release, authoritative stop watermarks and late receipts. */
public final class GunBeamLifecycleDeterministicTest {
    private static int assertions;

    public static void main(String[] args) {
        run();
    }

    public static void run() {
        UUID local = UUID.randomUUID();
        check(GunBeamLifecycle.accept(local, 41, true), "The first accepted local shot opens the beam stream");
        GunBeamLifecycle.stopLocal(local);
        check(!GunBeamLifecycle.accept(local, 42, true), "A late local receipt cannot resurrect a stopped beam");
        GunBeamLifecycle.beginLocal(local);
        check(GunBeamLifecycle.accept(local, 43, true), "A new local press opens a fresh beam generation");

        UUID observer = UUID.randomUUID();
        check(GunBeamLifecycle.accept(observer, 80, false), "An observer accepts the first authoritative pulse");
        GunBeamLifecycle.stopAuthoritative(observer, 80);
        check(!GunBeamLifecycle.accept(observer, 80, false), "A repeated stopped pulse remains suppressed");
        check(GunBeamLifecycle.accept(observer, 81, false), "A later authoritative stream may start again");
        check(!GunBeamLifecycle.accept(observer, 79, false), "An older pulse cannot replace the newer stream");
        GunBeamLifecycle.stopAuthoritative(observer, 80);
        check(GunBeamLifecycle.accept(observer, 82, false), "A delayed old stop cannot close a newer stream");
        GunBeamLifecycle.stopAuthoritative(local, 43);
        check(GunBeamLifecycle.accept(local, 44, true), "A fresh accepted shot resumes after authoritative starvation");
        GunBeamLifecycle.clear();
        check(GunBeamLifecycle.accept(observer, 1, false), "World cleanup removes stale lifecycle state");
        System.out.println("PASS gun beam lifecycle: " + assertions + " assertions");
    }

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
