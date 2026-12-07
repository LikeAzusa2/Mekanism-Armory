package dev.likeazusa2.mekanismarmory.common.multiblock;

public enum StructurePart {
    CASING("casing", false), GLASS("glass", false), PORT("port", false),
    CONTROLLER("controller", false), CORE("core", true), COIL("coil", true), INJECTOR("injector", true);
    public final String id;
    public final boolean internal;
    StructurePart(String id, boolean internal) { this.id = id; this.internal = internal; }
}
