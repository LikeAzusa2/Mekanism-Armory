package dev.likeazusa2.mekanismarmory.common.multiblock;

import java.util.List;

public enum ArmoryPortMode {
    ENERGY_INPUT, ENERGY_OUTPUT, PRIMARY_INPUT, SECONDARY_INPUT, CATALYST_INPUT, CHEMICAL_OUTPUT;
    public static List<ArmoryPortMode> modes(MegastructureKind kind) {
        return kind == MegastructureKind.FUSION
              ? List.of(ENERGY_INPUT, ENERGY_OUTPUT, PRIMARY_INPUT, SECONDARY_INPUT, CATALYST_INPUT)
              : kind == MegastructureKind.CONDENSER ? List.of(ENERGY_INPUT, PRIMARY_INPUT, SECONDARY_INPUT, CHEMICAL_OUTPUT)
              : List.of(ENERGY_INPUT, PRIMARY_INPUT, CHEMICAL_OUTPUT);
    }
    public String translationKey(MegastructureKind kind) {
        return "multiblock.mekanismarmory.port." + (this == SECONDARY_INPUT && kind == MegastructureKind.CONDENSER
              ? "lithium_input" : name().toLowerCase(java.util.Locale.ROOT));
    }
}
