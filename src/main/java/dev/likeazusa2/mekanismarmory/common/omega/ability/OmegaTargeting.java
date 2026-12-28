package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Read the four selectors from one installed unit. Players have a separate opt-in. */
record OmegaTargeting(boolean players, boolean hostile, boolean neutral, boolean friendly) {
    static OmegaTargeting of(OmegaModule module) {
        return new OmegaTargeting(module.flag("target_players"), module.flag("target_hostile"),
              module.flag("target_neutral"), module.flag("target_friendly"));
    }

    boolean any() {
        return players || hostile || neutral || friendly;
    }

    boolean includes(LivingEntity candidate) {
        if (candidate instanceof Player) return players;
        return switch (QuantumJudgmentCombat.classify(candidate)) {
            case HOSTILE -> hostile;
            case NEUTRAL -> neutral;
            case FRIENDLY -> friendly;
        };
    }

    static Vec3 nearestPoint(AABB box, Vec3 eye) {
        return new Vec3(Math.clamp(eye.x, box.minX, box.maxX), Math.clamp(eye.y, box.minY, box.maxY),
              Math.clamp(eye.z, box.minZ, box.maxZ));
    }
}
