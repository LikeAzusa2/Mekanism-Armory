package dev.likeazusa2.mekanismarmory.client.audio;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Mixer routing and the order in which the sound browser auditions events. */
public enum ArmorySoundGroup {
    MASTER("master"),
    FIRE("fire", "rifle.fire.normal", "rifle.fire.armor_piercing", "rifle.fire.explosive", "rifle.fire.laser",
          "rifle.fire.radiation", "rifle.acid.start", "rifle.acid.loop", "rifle.acid.stop", "sniper.fire.starpiercer",
          "sniper.fire.nullpoint", "pistol.fire"),
    IMPACT("impact", "rifle.impact.metal", "rifle.impact.stone", "rifle.impact.wood", "rifle.impact.flesh",
          "rifle.impact.water", "rifle.impact.shield", "rifle.acid.contact", "rifle.burn.start", "rifle.burn.loop", "rifle.burn.stop",
          "sniper.impact.stone", "sniper.impact.metal", "sniper.impact.soft", "sniper.impact.phase",
          "sniper.impact.deflect", "pistol.impact"),
    HANDLING("handling", "rifle.mag_in", "rifle.mag_out", "rifle.vent", "rifle.seal", "weapon.feed", "sniper.mag_out",
          "sniper.mag_in", "sniper.bolt", "pistol.mag_out", "pistol.mag_in"),
    SIGNAL("signal", "pistol.lock", "sniper.charge", "sniper.ready", "weapon.empty", "weapon.empty_canister",
          "weapon.power_low", "qio.withdraw", "qio.deposit"),
    INDUSTRY("industry", "tile.assembler", "tile.precision",
          "fusion.start", "tile.fusion", "fusion.stop",
          "corona.start", "tile.corona", "corona.stop",
          "synthesis.start", "tile.synthesis", "synthesis.stop",
          "condenser.start", "tile.condenser", "condenser.stop",
          "electrolysis.start", "tile.electrolysis", "electrolysis.stop",
          "distillation.start", "tile.distillation", "distillation.stop",
          "rotary.start", "tile.rotary", "rotary.stop",
          "lunar.start", "lunar.hum", "lunar.stop", "builder.complete"),
    POWER("power", "edge.strike", "edge.fission", "quantum.charge", "quantum.release", "omega.fold_out", "omega.fold_in",
          "omega.shield_break", "omega.anchor", "horizon.scan", "horizon.interference",
          "horizon.lock", "horizon.enter", "horizon.return", "horizon.land", "horizon.ambience");

    public final String key;
    public final List<String> events;
    private static final Map<String, ArmorySoundGroup> ROUTES = new HashMap<>();

    static {
        for (var group : values()) {
            for (String id : group.events) {
                if (ROUTES.put(id, group) != null) throw new IllegalArgumentException("Duplicate Armory sound group for " + id);
            }
        }
    }

    ArmorySoundGroup(String key, String... events) {
        this.key = key;
        this.events = List.of(events);
    }

    public static ArmorySoundGroup route(String path) {
        return ROUTES.getOrDefault(path, MASTER);
    }

    public static float gain(int master, int group) {
        return (master * group) / 10_000F;
    }
}
