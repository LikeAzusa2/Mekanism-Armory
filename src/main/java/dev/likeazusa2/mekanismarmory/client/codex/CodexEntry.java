package dev.likeazusa2.mekanismarmory.client.codex;

import java.util.List;
import net.minecraft.client.resources.language.I18n;

record CodexEntry(String id, int x, int y, String shape, String icon, String view, int color, List<String> links) {
    static final List<CodexEntry> ALL = List.of(
          new CodexEntry("ch1_intro", 0, 1, "SQ", "field_codex", "GALLERY", 0x55ff99, List.of()),
          new CodexEntry("ch1_alloys_branch", 2, 0, "SQ", "alloy_carburized", "RECIPE", 0x55ff99, List.of("ch1_intro")),
          new CodexEntry("ch1_processor", 2, 2, "OCT", "precision_processor", "RECIPE", 0x55ff99, List.of("ch1_intro")),
          new CodexEntry("ch1_assembler", 4, 2, "OCT", "ammunition_assembler", "RECIPE", 0x55ff99, List.of("ch1_processor")),
          new CodexEntry("ch1_ammo_packs", 6, 1, "OCT", "meka_ap01", "RECIPE", 0x58c8ff, List.of("ch1_alloys_branch", "ch1_assembler")),
          new CodexEntry("ch2_edge", 0, 0, "OCT", "atomic_edge", "RECIPE", 0x55ff99, List.of()),
          new CodexEntry("ch2_ammo_craft", 0, 2, "SQ", "shielding_liner", "RECIPE", 0x55ff99, List.of()),
          new CodexEntry("ch2_rifle", 2, 1, "OCT", "meka_rifle", "RECIPE", 0x58c8ff, List.of("ch2_ammo_craft")),
          new CodexEntry("ch2_sniper", 4, 0, "OCT", "meka_sniper", "RECIPE", 0xf0b040, List.of("ch2_rifle")),
          new CodexEntry("ch2_pistol", 4, 2, "OCT", "meka_pistol", "RECIPE", 0x55ff99, List.of("ch2_ammo_craft")),
          new CodexEntry("ch3_tier_alloys", 0, 1, "SQ", "alloy_radiant", "RECIPE", 0x55ff99, List.of()),
          new CodexEntry("ch3_factories", 2, 0, "OCT", "radiant_infusing_factory", "RECIPE", 0xf0b040, List.of("ch3_tier_alloys")),
          new CodexEntry("ch3_storage", 2, 2, "SQ", "singularity_energy_cube", "RECIPE", 0xb878ff, List.of("ch3_tier_alloys")),
          new CodexEntry("ch3_pipes", 4, 0, "OCT", "phase_logistical_transporter", "RECIPE", 0x58c8ff, List.of("ch3_factories")),
          new CodexEntry("ch3_wireless", 6, 0, "OCT", "wireless_linker", "GALLERY", 0x58c8ff, List.of("ch3_pipes")),
          new CodexEntry("ch3_pump", 4, 2, "SQ", "industrial_electric_pump", "RECIPE", 0x55ff99, List.of("ch3_storage")),
          new CodexEntry("ch3_electrolysis", 6, 1, "PULSE", "electrolytic_casing", "MULTIBLOCK", 0x55ff99, List.of("ch3_pump")),
          new CodexEntry("ch3_distill_rotary", 6, 2, "PULSE", "distillation_casing", "MULTIBLOCK", 0x58c8ff, List.of("ch3_pump")),
          new CodexEntry("ch4_multiblock_basics", 0, 1, "SQ", "antimatter_fusion_reactor_casing", "GALLERY", 0x55ff99, List.of()),
          new CodexEntry("ch4_fusion", 2, 0, "OCT", "antimatter_fusion_reactor_core", "MULTIBLOCK", 0x55ff99, List.of("ch4_multiblock_basics")),
          new CodexEntry("ch4_synthesis", 2, 2, "OCT", "antimatter_synthesis_array_focus_coil", "MULTIBLOCK", 0xb878ff, List.of("ch4_multiblock_basics")),
          new CodexEntry("ch4_condenser", 4, 2, "OCT", "dark_matter_condenser_core", "MULTIBLOCK", 0x58c8ff, List.of("ch4_synthesis")),
          new CodexEntry("ch4_lunar", 6, 2, "PULSE", "dark_matter_condenser_array_emitter", "MULTIBLOCK", 0x55ff99, List.of("ch4_condenser", "ch4_fusion")),
          new CodexEntry("ch4_corona", 6, 0, "PULSE", "corona_focusing_pole", "MULTIBLOCK", 0xf0b040, List.of("ch4_fusion", "ch4_lunar")),
          new CodexEntry("ch5_omega_suit", 0, 1, "PULSE", "meka_omega_bodyarmor", "RECIPE", 0x55ff99, List.of()),
          new CodexEntry("ch5_horizon_anchor", 2, 0, "OCT", "module_event_horizon_unit", "RECIPE", 0xb878ff, List.of("ch5_omega_suit")),
          new CodexEntry("ch5_phase_inertia", 2, 2, "SQ", "module_phase_isolation_unit", "RECIPE", 0x58c8ff, List.of("ch5_omega_suit")),
          new CodexEntry("ch5_fold", 4, 2, "OCT", "module_vector_fold_unit", "RECIPE", 0x55ff99, List.of("ch5_phase_inertia")),
          new CodexEntry("ch5_tactical_servo", 4, 0, "OCT", "module_fire_control_servo_unit", "RECIPE", 0x58c8ff, List.of("ch5_horizon_anchor")),
          new CodexEntry("ch5_full_kit", 6, 1, "PULSE", "meka_omega_helmet", "CHECKLIST", 0x55ff99, List.of("ch5_tactical_servo", "ch5_fold")),
          new CodexEntry("ch6_anomaly", 0, 1, "OCT", "dark_matter_condenser_array_emitter", "GALLERY", 0x55ff99, List.of()),
          new CodexEntry("ch6_crossing", 2, 1, "PULSE", "meka_omega_bodyarmor", "CHECKLIST", 0xb878ff, List.of("ch6_anomaly")),
          new CodexEntry("ch6_dimension", 4, 0, "OCT", "starrock", "GALLERY", 0xb878ff, List.of("ch6_crossing")),
          new CodexEntry("ch6_outpost", 4, 2, "OCT", "emergency_return_beacon", "GALLERY", 0x58c8ff, List.of("ch6_crossing")),
          new CodexEntry("ch6_signal", 6, 1, "PULSE", "observation_terminal", "GALLERY", 0xb878ff, List.of("ch6_dimension", "ch6_outpost")));

    int chapter() { return id.charAt(2) - '0'; }
    String text(String part) { return I18n.get("codex.mekanismarmory." + id + "." + part); }
}
