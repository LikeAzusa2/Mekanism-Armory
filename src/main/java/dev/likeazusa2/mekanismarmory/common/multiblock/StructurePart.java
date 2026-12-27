package dev.likeazusa2.mekanismarmory.common.multiblock;

public enum StructurePart {
    CASING("casing", false), GLASS("glass", false), PORT("port", false),
    CONTROLLER("controller", false), CORE("core", true), COIL("coil", true), INJECTOR("injector", true),
    SUPPORT("support", false), COLLECTION("collection", false), CONSTRAINT("constraint", false),
    ARRAY_EMITTER("array_emitter", false),
    INDUCTION_RING("induction_ring", false), ENERGY_BRIDGE("energy_bridge", false), FOCUSING_POLE("focusing_pole", false),
    FOCUS_COIL("focus_coil", true);

    public boolean segment() { return this == SUPPORT || this == COLLECTION || this == CONSTRAINT; }
    public boolean lunar() { return segment() || this == ARRAY_EMITTER; }
    public final String id;
    public final boolean internal;
    StructurePart(String id, boolean internal) { this.id = id; this.internal = internal; }
}
