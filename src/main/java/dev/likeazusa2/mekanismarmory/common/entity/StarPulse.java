package dev.likeazusa2.mekanismarmory.common.entity;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolScan;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

/** A short-lived game effect. Only the server selects a mark and advances the pulse. */
public final class StarPulse extends Projectile {
    public static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE, MekanismArmory.id("star_pulse"));
    public static final int DIRECT_DAMAGE = 8;
    public static final int MARKED_DAMAGE = 12;
    public static final int LIFETIME = 16;
    public static final int AFTERGLOW = 3;
    public static final int RANGE = 40;
    public static final double SPEED = 3;
    // Two bits for the terminal visual, three for the panel slot. No target identity leaves the server here.
    private static final int OUTCOME = 3;
    private static final EntityDataAccessor<Byte> RESULT = SynchedEntityData.defineId(StarPulse.class, EntityDataSerializers.BYTE);
    private LivingEntity mark;
    private int bonusDamage;
    private Vec3 lastMark;
    private Vec3 arc;
    private double span;
    private double travelled;
    private boolean obstructed;
    private int fade;

    public StarPulse(EntityType<? extends StarPulse> type, Level level) {
        super(type, level);
        setNoGravity(true);
    }

    public static StarPulse create(ServerPlayer player, @Nullable LivingEntity target, int slot, int bonusDamage) {
        StarPulse pulse = new StarPulse(ArmoryPistolItems.PULSE.get(), player.level());
        pulse.setOwner(player);
        WeaponMuzzle.Launch start = WeaponMuzzle.resolve(player, WeaponMuzzle.Kind.PISTOL, RANGE);
        pulse.setPos(start.origin());
        pulse.setDeltaMovement(start.direction().scale(SPEED));
        pulse.obstructed = start.obstructed();
        if (target != null) {
            if (slot < 0 || slot >= PistolScan.MAX_SLOTS) throw new IllegalArgumentException("Invalid SP01 slot");
            pulse.entityData.set(RESULT, (byte) ((slot + 1) << 2));
            pulse.mark = target;
            pulse.bonusDamage = bonusDamage;
            pulse.lastMark = PistolScan.center(target);
            pulse.span = Math.max(1, pulse.lastMark.distanceTo(start.origin()));
            // Reuse the three existing visual arcs without widening them for the extra slots.
            double scale = Math.min(1, pulse.span / 18);
            Vec3 lateral = player.getViewVector(1).cross(new Vec3(0, 1, 0)).normalize();
            pulse.arc = lateral.scale((slot % PistolScan.BASE_SLOTS - 1) * 1.45 * scale).add(0, (.68 + (slot % PistolScan.BASE_SLOTS == 1 ? .85 : 0)) * scale, 0);
        }
        return pulse;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(RESULT, (byte) 0);
    }

    public boolean flying() { return !isRemoved() && (entityData.get(RESULT) & OUTCOME) == 0; }
    public boolean accepted() { return (entityData.get(RESULT) & OUTCOME) == 2; }
    public int slot() { return (entityData.get(RESULT) >>> 2) - 1; }
    public int fadeTicks() { return fade; }
    public double travelled() { return travelled; }

    @Override
    public void tick() {
        if (!level().isClientSide && !GunCollision.isLoaded(level(), position())) {
            discard();
            return;
        }
        super.tick();
        if (!flying()) {
            if (++fade >= AFTERGLOW && !level().isClientSide) discard();
            return;
        }
        if (level().isClientSide) return;
        if (!(getOwner() instanceof ServerPlayer player) || !player.isAlive() || player.level() != level()
              || player.isRemoved() || player.isSpectator() || tickCount > LIFETIME || travelled >= RANGE) {
            finish(false);
            return;
        }
        Vec3 start = position();
        double step = Math.min(SPEED, RANGE - travelled);
        Vec3 movement = getDeltaMovement().normalize().scale(step);
        if (mark != null && !obstructed) {
            Vec3 point = PistolScan.center(mark);
            if (point.distanceToSqr(lastMark) > 36 || !PistolScan.Filters.of(player).allows(player, mark)
                  || mark.isInvisibleTo(player) || !GunCollision.isLoaded(level(), point)) {
                finish(false);
                return;
            }
            lastMark = point;
            double remaining = start.distanceTo(point);
            // Advance along the remaining quadratic arc. Never search for another entity.
            double t = Math.min(1, step / Math.max(.001, remaining));
            Vec3 bend = arc.scale(4 * t * (1 - t) * Math.pow(Math.min(1, remaining / span), 2));
            movement = point.subtract(start).scale(t).add(bend);
            if (movement.lengthSqr() > step * step) movement = movement.normalize().scale(step);
        }
        Vec3 end = start.add(movement);
        HitResult hit = GunCollision.trace(level(), start, end, player, .12, candidate -> candidate != this);
        Vec3 point = hit.getLocation();
        travelled += start.distanceTo(point);
        setPos(point);
        setDeltaMovement(movement);
        if (hit.getType() == HitResult.Type.MISS) {
            if (obstructed || point.distanceToSqr(end) > 1E-8 || travelled >= RANGE - 1E-6 || tickCount >= LIFETIME
                  || mark != null && lastMark.distanceToSqr(point) < 1E-8) finish(false);
            return;
        }
        // Close the flight before invoking external hooks. Re-entrant ticks cannot repeat this hit.
        finish(false);
        if (EventHooks.onProjectileImpact(this, hit)) return;
        if (hit.getType() == HitResult.Type.BLOCK) {
            impactSound();
            return;
        }
        if (!(hit instanceof EntityHitResult contact)) return;
        Entity part = contact.getEntity();
        if (!(GunCollision.root(part) instanceof LivingEntity target) || !PistolScan.legal(player, target)
              || mark != null && (mark != target || !PistolScan.Filters.of(player).allows(player, target))) return;
        DamageSource source = new DamageSource(level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(DAMAGE),
              this, player);
        if (part.hurt(source, mark == null ? DIRECT_DAMAGE : MARKED_DAMAGE + bonusDamage)) {
            finish(true);
            impactSound();
        }
    }

    private void impactSound() {
        level().playSound(null, getX(), getY(), getZ(), ArmorySounds.PISTOL_IMPACT.get(),
              SoundSource.PLAYERS, .42F, 1F);
    }

    private void finish(boolean success) {
        entityData.set(RESULT, (byte) ((entityData.get(RESULT) & ~OUTCOME) | (success ? 2 : 1)));
        setDeltaMovement(Vec3.ZERO);
    }
}
