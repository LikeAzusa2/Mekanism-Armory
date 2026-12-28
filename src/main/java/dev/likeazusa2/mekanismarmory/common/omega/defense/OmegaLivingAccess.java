package dev.likeazusa2.mekanismarmory.common.omega.defense;

/** Only native state needed to validate a live wearer's continuity. */
public interface OmegaLivingAccess {
    boolean armory$integrityReady();
    OmegaIntegrity.State armory$integrityState();
    void armory$integrityState(OmegaIntegrity.State state);
    boolean armory$rawDead();
    void armory$rawDead(boolean dead);
    int armory$rawDeathTime();
    void armory$rawDeathTime(int ticks);
}
