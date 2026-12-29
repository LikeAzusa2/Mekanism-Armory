package dev.likeazusa2.mekanismarmory.common.codex;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;

/** Stable bit order in the player's save. Append new IDs at the end. */
public final class CodexIndex {
    private CodexIndex() {}

    public static final List<String> IDS = List.of(
          "ch1_intro", "ch1_alloys_branch", "ch1_processor", "ch1_assembler", "ch1_ammo_packs",
          "ch2_edge", "ch2_ammo_craft", "ch2_rifle", "ch2_sniper", "ch2_pistol",
          "ch3_tier_alloys", "ch3_factories", "ch3_storage", "ch3_pipes", "ch3_wireless",
          "ch3_pump", "ch3_electrolysis", "ch3_distill_rotary", "ch4_multiblock_basics", "ch4_fusion",
          "ch4_synthesis", "ch4_condenser", "ch4_lunar", "ch4_corona", "ch5_omega_suit",
          "ch5_horizon_anchor", "ch5_phase_inertia", "ch5_fold", "ch5_tactical_servo", "ch5_full_kit",
          "ch6_anomaly", "ch6_crossing", "ch6_dimension", "ch6_outpost", "ch6_signal");

    static long bit(String node) {
        int index = IDS.indexOf(node);
        return index < 0 ? 0L : 1L << index;
    }

    static String path(ItemStack stack) {
        if (stack.isEmpty()) return "";
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return MekanismArmory.MOD_ID.equals(id.getNamespace()) ? id.getPath() : "";
    }

    public static String node(String path) {
        return switch (path) {
            case "" -> "";
            case "field_codex" -> "ch1_intro";
            case "alloy_carburized", "alloy_conductive" -> "ch1_alloys_branch";
            case "precision_processor" -> "ch1_processor";
            case "ammunition_assembler" -> "ch1_assembler";
            case "meka_rifle", "module_laser_amplification_unit", "module_radiation_projection_unit",
                 "module_kinetic_firing_unit", "module_chemical_spraying_unit" -> "ch2_rifle";
            case "meka_sniper", "module_electromagnetic_acceleration_unit" -> "ch2_sniper";
            case "meka_pistol", "module_pulse_amplification_unit", "module_rapid_acquisition_unit",
                 "module_wide_scan_unit" -> "ch2_pistol";
            case "atomic_edge" -> "ch2_edge";
            case "pipeline_tuner" -> "ch3_pipes";
            case "wireless_linker" -> "ch3_wireless";
            case "industrial_electric_pump" -> "ch3_pump";
            case "multiblock_builder" -> "ch4_multiblock_basics";
            case "dark_matter_condenser_array_emitter", "dark_matter_condenser_support",
                 "dark_matter_condenser_constraint", "dark_matter_condenser_collection" -> "ch4_lunar";
            case "dark_matter_seed" -> "ch4_condenser";
            case "module_event_horizon_unit", "module_continuity_anchor_unit" -> "ch5_horizon_anchor";
            case "module_phase_isolation_unit", "module_inertial_lock_unit" -> "ch5_phase_inertia";
            case "module_vector_fold_unit" -> "ch5_fold";
            case "module_tactical_analysis_unit", "module_fire_control_servo_unit" -> "ch5_tactical_servo";
            case "observation_terminal", "return_beacon_pylon", "emergency_return_beacon" -> "ch6_outpost";
            case "star_ring_fragment" -> "ch6_signal";
            case "event_horizon_substrate", "starrock_regolith" -> "ch6_dimension";
            default -> category(path);
        };
    }

    private static String category(String path) {
        if (path.startsWith("meka_ap")) return "ch1_ammo_packs";
        if (path.startsWith("module_")) return "ch2_edge";
        if (path.startsWith("alloy_") || path.startsWith("enriched_") || path.endsWith("_control_circuit")) return "ch3_tier_alloys";
        if (path.endsWith("_factory") || path.endsWith("_tier_installer")) return "ch3_factories";
        if (path.endsWith("_tank") || path.endsWith("_energy_cube") || path.endsWith("_bin")
              || path.contains("_induction_") && !path.startsWith("corona_") || path.startsWith("qio_drive_")) return "ch3_storage";
        if (path.endsWith("_cable") || path.endsWith("_pipe") || path.endsWith("_tube") || path.endsWith("_transporter")
              || path.endsWith("_conductor")) return "ch3_pipes";
        if (path.startsWith("electrolytic_") || path.endsWith("_electrode")) return "ch3_electrolysis";
        if (path.startsWith("distillation_") || path.startsWith("phase_rotary_") || path.endsWith("_rotary_coil") || path.endsWith("_distillation_tray")) return "ch3_distill_rotary";
        if (path.startsWith("antimatter_fusion_")) return "ch4_fusion";
        if (path.startsWith("antimatter_synthesis_")) return "ch4_synthesis";
        if (path.startsWith("dark_matter_condenser_")) return "ch4_condenser";
        if (path.startsWith("corona_")) return "ch4_corona";
        if (path.startsWith("meka_omega_")) return "ch5_omega_suit";
        if (path.startsWith("outpost_")) return "ch6_outpost";
        if (path.endsWith("starrock")) return "ch6_dimension";
        if (path.startsWith("round_") || path.contains("magazine") || path.contains("canister")
              || path.endsWith("_steel") || path.endsWith("_casing") || path.endsWith("_blank") || path.endsWith("_liner")
              || path.endsWith("_tip") || path.endsWith("_nullpoint_core")) return "ch2_ammo_craft";
        return "";
    }
}
