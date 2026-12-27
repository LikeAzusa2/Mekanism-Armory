package dev.likeazusa2.mekanismarmory.common.multiblock;

import java.util.List;
import net.minecraft.network.chat.Component;

public enum ArmoryPortMode {
    ENERGY_INPUT, ENERGY_OUTPUT, PRIMARY_INPUT, SECONDARY_INPUT, CATALYST_INPUT, CHEMICAL_OUTPUT;
    public static List<ArmoryPortMode> modes(MegastructureKind kind) {
        if (kind == MegastructureKind.CORONA) return List.of(ENERGY_INPUT, ENERGY_OUTPUT, PRIMARY_INPUT);
        return kind == MegastructureKind.FUSION
              ? List.of(ENERGY_INPUT, ENERGY_OUTPUT, PRIMARY_INPUT, SECONDARY_INPUT, CATALYST_INPUT)
              : kind == MegastructureKind.CONDENSER ? List.of(ENERGY_INPUT, PRIMARY_INPUT, SECONDARY_INPUT, CHEMICAL_OUTPUT)
              : List.of(ENERGY_INPUT, PRIMARY_INPUT, CHEMICAL_OUTPUT);
    }
    public ArmoryPortMode next(MegastructureKind kind) {
        var modes = modes(kind);
        return modes.get((modes.indexOf(this) + 1) % modes.size());
    }

    public Component label(MegastructureKind kind) {
        var text = Component.translatable(translationKey(kind));
        if (kind == MegastructureKind.CORONA) return text.withColor(switch (this) {
            case ENERGY_INPUT -> 0x79CDF2;
            case ENERGY_OUTPUT -> 0x60E4AA;
            case PRIMARY_INPUT -> 0xBF9BEB;
            default -> throw new IllegalArgumentException("Invalid corona mode: " + this);
        });
        if (kind != MegastructureKind.CONDENSER) return text;
        return text.withColor(switch (this) {
            case ENERGY_INPUT -> 0x48ED95;
            case PRIMARY_INPUT -> 0xFFBF43;
            case SECONDARY_INPUT -> 0x48BEFF;
            case CHEMICAL_OUTPUT -> 0xFF635C;
            default -> throw new IllegalArgumentException("Invalid condenser mode: " + this);
        });
    }

    public String translationKey(MegastructureKind kind) {
        String name = switch (this) {
            case PRIMARY_INPUT -> switch (kind) {
                case FUSION -> "deuterium_input";
                case SYNTHESIS -> "hydrogen_input";
                case CONDENSER -> "antimatter_input";
                case CORONA -> "dark_matter_input";
            };
            case ENERGY_INPUT -> kind == MegastructureKind.CORONA ? "ignition_input" : "energy_input";
            case SECONDARY_INPUT -> kind == MegastructureKind.CONDENSER ? "lithium_input" : "secondary_input";
            case CHEMICAL_OUTPUT -> kind == MegastructureKind.CONDENSER ? "dark_matter_output" : "antimatter_output";
            default -> name().toLowerCase(java.util.Locale.ROOT);
        };
        return "multiblock.mekanismarmory.port." + name;
    }
}
