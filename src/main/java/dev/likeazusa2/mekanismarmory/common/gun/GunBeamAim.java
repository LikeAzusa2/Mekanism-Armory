package dev.likeazusa2.mekanismarmory.common.gun;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import mekanism.api.lasers.ILaserDissipation;
import mekanism.common.capabilities.Capabilities;
import dev.likeazusa2.mekanismarmory.common.network.GunImpactPayload;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Visual-only sampling of the current aim; the server's paid hits remain unchanged. */
public final class GunBeamAim {
    private GunBeamAim() {
    }

    /** Keeps the real animated muzzle and native convergence, guarding every segment against loaded-world collisions. */
    public static Segment sample(Player shooter, Vec3 muzzle, GunMode mode, double range, float partial,
          @Nullable GunImpactPayload authoritativeImpact) {
        Vec3 eye = shooter.getEyePosition(partial);
        HitResult guard = GunCollision.trace(shooter.level(), eye, muzzle, shooter, 0);
        if (guard.getType() != HitResult.Type.MISS || guard.getLocation().distanceToSqr(muzzle) > 1E-8) {
            Vec3 point = guard.getLocation();
            Vec3 origin = point.subtract(muzzle.subtract(eye).normalize().scale(Math.min(.002, eye.distanceTo(point))));
            return new Segment(origin, point);
        }
        Vec3 look = shooter.getViewVector(partial).normalize();
        HitResult sight = GunCollision.trace(shooter.level(), eye, eye.add(look.scale(range)), shooter,
              GunCollision.DEFAULT_INFLATION);
        double convergence = Math.min(range, Math.max(8, eye.distanceTo(sight.getLocation())));
        Vec3 direction = eye.add(look.scale(convergence)).subtract(muzzle).normalize();
        Vec3 end = muzzle.add(direction.scale(range));
        Vec3 cursor = muzzle;
        Set<Entity> crossed = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int guardIndex = 0; guardIndex < 64; guardIndex++) {
            // Zero additional inflation keeps the rendered endpoint on the actual entity surface, including multipart hits.
            HitResult hit = GunCollision.trace(shooter.level(), cursor, end, shooter, 0,
                  candidate -> !crossed.contains(GunCollision.rootIdentity(candidate)));
            Vec3 point = hit.getLocation();
            if (!(hit instanceof EntityHitResult entityHit) || mode != GunMode.LASER) {
                return new Segment(muzzle, point);
            }
            Entity target = entityHit.getEntity();
            // A server-cancelled/blocked hit stays opaque while its reported endpoint still identifies this surface.
            // Future native damage events cannot be predicted by this read-only visual sample.
            boolean knownTerminal = authoritativeImpact != null && mode == authoritativeImpact.mode()
                  && GunCollision.rootIdentity(target).getId() == authoritativeImpact.targetId();
            if ((knownTerminal && !authoritativeImpact.accepted()) || !refracts(shooter, target)
                  || point.distanceToSqr(end) <= 1E-6) {
                return new Segment(muzzle, point);
            }
            crossed.add(GunCollision.rootIdentity(target));
            cursor = point.add(direction.scale(1E-3));
        }
        return new Segment(muzzle, cursor);
    }

    /** Only native armor with a positive surviving refracted share permits ordinary laser continuation. */
    private static boolean refracts(Player shooter, Entity target) {
        LivingEntity living = target instanceof LivingEntity direct ? direct
              : GunCollision.root(target) instanceof LivingEntity root ? root : null;
        if (living == null || living.isInvulnerable() || !GunDamage.canHit(shooter, living)) {
            return false;
        }
        double dissipation = 0;
        double refraction = 0;
        for (ItemStack armor : living.getArmorSlots()) {
            if (armor.isEmpty()) continue;
            ILaserDissipation capability = armor.getCapability(Capabilities.LASER_DISSIPATION);
            if (capability == null) continue;
            dissipation += capability.getDissipationPercent();
            refraction += capability.getRefractionPercent();
            if (dissipation >= 1) break;
        }
        // Matches the sign of LaserHit.armorInput's clamped, post-dissipation refracted share, without applying a hit.
        return Math.max(0, Math.min(1, dissipation)) < 1 && Math.max(0, Math.min(1, refraction)) > 0;
    }

    public record Segment(Vec3 from, Vec3 to) {
    }
}
