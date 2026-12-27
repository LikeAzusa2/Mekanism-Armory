package dev.likeazusa2.mekanismarmory.common.sniper;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.combat.QuantumExecutionDeathLogic;
import dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat;
import dev.likeazusa2.mekanismarmory.common.gun.GunDamage;
import dev.likeazusa2.mekanismarmory.common.network.DisintegrationVisuals;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperEntities;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.MobSplitEvent;

/** A paid projectile impact may attempt exactly one legal root's native death. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class NullpointImpact {
    public static final ResourceKey<DamageType> DAMAGE_TYPE = ResourceKey.create(Registries.DAMAGE_TYPE,
          MekanismArmory.id("sniper_nullpoint"));

    private NullpointImpact() {
    }

    public static boolean disintegrating(LivingEntity target) {
        return Boolean.TRUE.equals(target.getExistingDataOrNull(ArmorySniperEntities.NULLPOINT_DEATH)) && target.isDeadOrDying();
    }

    @SubscribeEvent
    public static void onSplit(MobSplitEvent event) {
        if (disintegrating(event.getParent())) event.setCanceled(true);
    }

    public static QuantumExecutionDeathLogic.Outcome apply(Entity projectile, ServerPlayer shooter, Entity impacted, Vec3 direction) {
        LivingEntity target = GunDamage.livingRoot(impacted);
        if (target == null || target.level() != shooter.level() || !GunDamage.canHit(shooter, impacted)
              || !QuantumJudgmentCombat.isLegalTarget(shooter, target) || target.isInvulnerable()) {
            return QuantumExecutionDeathLogic.Outcome.REJECTED;
        }
        var holder = target.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolder(DAMAGE_TYPE);
        if (holder.isEmpty()) return QuantumExecutionDeathLogic.Outcome.REJECTED;
        DamageSource source = new DamageSource(holder.get(), projectile, shooter);
        // Direct death skips hurt, so explicitly retain ordinary source-aware immunity before touching health.
        if (target.isInvulnerableTo(source) || target.isInvulnerableTo(target.damageSources().playerAttack(shooter))) {
            return QuantumExecutionDeathLogic.Outcome.REJECTED;
        }
        long sequence = DisintegrationVisuals.prepare(target, direction);
        boolean confirmed = false;
        try {
            var outcome = QuantumExecutionDeathLogic.execute(shooter, target, source, QuantumExecutionDeathLogic.DeathPolicy.HONOR_VETO);
            confirmed = outcome == QuantumExecutionDeathLogic.Outcome.CONFIRMED;
            return outcome;
        } finally {
            if (confirmed) DisintegrationVisuals.commit(target, sequence);
            else DisintegrationVisuals.cancel(target, sequence);
        }
    }
}
