package dev.likeazusa2.mekanismarmory.common.entity;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.gun.GunDamage;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperEntities;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperShotSpec;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperFeedback;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.NullpointImpact;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;

/** Finite, no-gravity swept projectile; at most three distinct living roots across its entire saved lifetime. */
public class ElectromagneticProjectile extends Projectile {
    public static final ResourceKey<DamageType> DAMAGE_TYPE = ResourceKey.create(Registries.DAMAGE_TYPE,
          MekanismArmory.id("sniper_electromagnetic"));
    public static final double SPEED = SniperShotSpec.SPEED;
    public static final int RANGE = SniperShotSpec.RANGE;
    public static final int MAX_VICTIMS = 3;
    private static final float[] DAMAGE_SHARES = {1.0F, 0.70F, 0.49F};
    private static final EntityDataAccessor<Float> DATA_DAMAGE = SynchedEntityData.defineId(ElectromagneticProjectile.class,
          EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DATA_PENETRATION = SynchedEntityData.defineId(ElectromagneticProjectile.class,
          EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<String> DATA_AMMO_TYPE = SynchedEntityData.defineId(ElectromagneticProjectile.class,
          EntityDataSerializers.STRING);
    private final Set<UUID> hitRoots = new HashSet<>();
    private double penetration = 0.75D;
    private double travelled;

    public ElectromagneticProjectile(EntityType<? extends ElectromagneticProjectile> type, Level level) {
        super(type, level);
        setNoGravity(true);
    }

    /** Configures but does not spawn: resource commitment and spawn acceptance belong to SniperActions. */
    public static ElectromagneticProjectile create(ServerLevel level, ServerPlayer owner, SniperShotSpec spec) {
        ElectromagneticProjectile projectile = create(level, owner, spec.damage(), spec.penetration());
        projectile.entityData.set(DATA_AMMO_TYPE, spec.ammoType().getSerializedName());
        projectile.setDeltaMovement(projectile.getDeltaMovement().normalize().scale(SniperShotSpec.speed(spec.ammoType())));
        return projectile;
    }

    public static ElectromagneticProjectile create(ServerLevel level, ServerPlayer owner, float damage, double penetration) {
        validate(damage, penetration, 0);
        ElectromagneticProjectile projectile = new ElectromagneticProjectile(ArmorySniperEntities.PROJECTILE.get(), level);
        projectile.setOwner(owner);
        projectile.entityData.set(DATA_DAMAGE, damage);
        projectile.entityData.set(DATA_PENETRATION, (float) penetration);
        projectile.penetration = penetration;
        WeaponMuzzle.Launch launch = WeaponMuzzle.resolve(owner, WeaponMuzzle.Kind.SNIPER, RANGE);
        projectile.setPos(launch.origin());
        Vec3 look = launch.direction();
        if (!finite(look) || look.lengthSqr() < 1.0E-12D) throw new IllegalArgumentException("Invalid server aim");
        projectile.setDeltaMovement(look.normalize().scale(SPEED));
        projectile.updateFlightRotation();
        projectile.yRotO = projectile.getYRot();
        projectile.xRotO = projectile.getXRot();
        return projectile;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(DATA_DAMAGE, 80.0F);
        builder.define(DATA_PENETRATION, 0.75F);
        builder.define(DATA_AMMO_TYPE, SniperAmmoType.STARPIERCER.getSerializedName());
    }

    public float getDamage() { return entityData.get(DATA_DAMAGE); }
    public double getPenetration() { return level().isClientSide() ? entityData.get(DATA_PENETRATION) : penetration; }
    public double getRange() { return RANGE; }
    public double getTravelled() { return travelled; }
    public int getHitCount() { return hitRoots.size(); }
    public SniperAmmoType getAmmoType() { return SniperAmmoType.byName(entityData.get(DATA_AMMO_TYPE)); }
    private int maximumVictims() { return getAmmoType() == SniperAmmoType.NULLPOINT ? 1 : MAX_VICTIMS; }

    @Override
    public void tick() {
        // Native baseTick reads the eye fluid through Level, so stop at unloaded endpoints before calling it.
        if (!level().isClientSide() && !GunCollision.isLoaded(level(), position())) {
            discard();
            return;
        }
        super.tick();
        setNoGravity(true);
        if (level().isClientSide()) {
            updateFlightRotation();
            return;
        }
        Vec3 motion = getDeltaMovement();
        if (!finite(motion) || motion.lengthSqr() < 1.0E-12D || travelled >= RANGE || hitRoots.size() >= maximumVictims()
              || tickCount > 32) {
            discard();
            return;
        }
        Vec3 start = position();
        Vec3 end = start.add(motion.normalize().scale(Math.min(motion.length(), RANGE - travelled)));
        Vec3 cursor = start;
        // Each successful pass adds one previously unseen root, bounding both this loop and the whole flight.
        while (!isRemoved()) {
            HitResult hit = GunCollision.trace(level(), cursor, end, getOwner(), GunCollision.DEFAULT_INFLATION,
                  candidate -> candidate != this && !hitRoots.contains(GunCollision.rootIdentity(candidate).getUUID()));
            Vec3 point = hit.getLocation();
            setPos(point);
            if (hit.getType() == HitResult.Type.MISS) {
                boolean unloadedBoundary = point.distanceToSqr(end) > 1.0E-8D;
                travelled += start.distanceTo(point);
                if (unloadedBoundary || travelled >= RANGE - 1.0E-6D) {
                    SniperFeedback.send(this, hit, hitRoots.size(), false, true);
                    discard();
                }
                break;
            }
            if (EventHooks.onProjectileImpact(this, hit) || !(hit instanceof EntityHitResult entityHit)) {
                travelled += start.distanceTo(point);
                SniperFeedback.send(this, hit, hitRoots.size(), false, true);
                discard();
                break;
            }
            Entity target = entityHit.getEntity();
            Entity root = GunCollision.rootIdentity(target);
            int victimIndex = hitRoots.size();
            if (!GunDamage.canHit(getOwner(), target)) {
                travelled += start.distanceTo(point);
                SniperFeedback.send(this, hit, victimIndex, false, true);
                discard();
                break;
            }
            hitRoots.add(root.getUUID());
            if (getAmmoType() == SniperAmmoType.NULLPOINT) {
                travelled += start.distanceTo(point);
                boolean accepted = false;
                try {
                    if (getOwner() instanceof ServerPlayer shooter) {
                        accepted = NullpointImpact.apply(this, shooter, target, motion.normalize())
                              == dev.likeazusa2.mekanismarmory.common.combat.QuantumExecutionDeathLogic.Outcome.CONFIRMED;
                    }
                } finally {
                    // A veto, protected target or failure ends this already-paid round, too. Never retry or penetrate.
                    SniperFeedback.send(this, hit, victimIndex, accepted, true);
                    discard();
                }
                break;
            }
            var holder = level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolder(DAMAGE_TYPE);
            if (holder.isEmpty()) {
                SniperFeedback.send(this, hit, victimIndex, false, true);
                discard();
                break;
            }
            DamageSource source = new DamageSource(holder.get(), this, getOwner());
            // Exact native hurt result: shield/full rejection ends the shot. No melee hooks or hurt interval reset.
            boolean accepted = GunDamage.hurt(target, source, getDamage() * DAMAGE_SHARES[victimIndex], penetration);
            boolean terminal = !accepted || hitRoots.size() >= MAX_VICTIMS;
            SniperFeedback.send(this, hit, victimIndex, accepted, terminal);
            if (terminal) {
                travelled += start.distanceTo(point);
                discard();
                break;
            }
            cursor = point;
        }
        updateFlightRotation();
    }

    private void updateFlightRotation() {
        Vec3 motion = getDeltaMovement();
        setYRot((float) Math.toDegrees(Math.atan2(motion.x, motion.z)));
        setXRot((float) Math.toDegrees(Math.atan2(motion.y, motion.horizontalDistance())));
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putFloat("SniperDamage", getDamage());
        tag.putString("SniperAmmoType", getAmmoType().getSerializedName());
        tag.putDouble("SniperPenetration", penetration);
        tag.putDouble("SniperTravelled", travelled);
        ListTag roots = new ListTag();
        for (UUID root : hitRoots) roots.add(NbtUtils.createUUID(root));
        tag.put("SniperHitRoots", roots);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        if (!tag.contains("SniperDamage", Tag.TAG_FLOAT) || !tag.contains("SniperPenetration", Tag.TAG_DOUBLE)
              || !tag.contains("SniperTravelled", Tag.TAG_DOUBLE) || !tag.contains("SniperHitRoots", Tag.TAG_LIST)) {
            throw new IllegalArgumentException("Incomplete electromagnetic projectile snapshot");
        }
        float damage = tag.getFloat("SniperDamage");
        double fraction = tag.getDouble("SniperPenetration");
        double distance = tag.getDouble("SniperTravelled");
        if (tag.contains("SniperAmmoType") && !tag.contains("SniperAmmoType", Tag.TAG_STRING)) {
            throw new IllegalArgumentException("Invalid electromagnetic ammunition identity");
        }
        SniperAmmoType ammoType = tag.contains("SniperAmmoType") ? SniperAmmoType.byName(tag.getString("SniperAmmoType"))
              : SniperAmmoType.STARPIERCER;
        validate(damage, fraction, distance);
        Tag rootsTag = tag.get("SniperHitRoots");
        if (!(rootsTag instanceof ListTag roots) || roots.size() > (ammoType == SniperAmmoType.NULLPOINT ? 1 : MAX_VICTIMS)
              || !roots.isEmpty() && roots.getElementType() != Tag.TAG_INT_ARRAY) {
            throw new IllegalArgumentException("Invalid electromagnetic root history");
        }
        hitRoots.clear();
        for (Tag root : roots) {
            if (!hitRoots.add(NbtUtils.loadUUID(root))) throw new IllegalArgumentException("Duplicate electromagnetic victim");
        }
        Tag motionTag = tag.get("Motion");
        if (!(motionTag instanceof ListTag motion) || motion.size() != 3 || motion.getElementType() != Tag.TAG_DOUBLE) {
            throw new IllegalArgumentException("Invalid electromagnetic projectile motion");
        }
        Vec3 savedMotion = new Vec3(motion.getDouble(0), motion.getDouble(1), motion.getDouble(2));
        if (!finite(savedMotion) || savedMotion.length() > SPEED + 1E-6) {
            throw new IllegalArgumentException("Invalid electromagnetic projectile motion");
        }
        // Restore both current high-speed flight and valid legacy 16-block/tick snapshots after Entity.load clamps Motion.
        setDeltaMovement(savedMotion);
        entityData.set(DATA_DAMAGE, damage);
        entityData.set(DATA_AMMO_TYPE, ammoType.getSerializedName());
        entityData.set(DATA_PENETRATION, (float) fraction);
        penetration = fraction;
        travelled = distance;
        setNoGravity(true);
    }

    private static void validate(float damage, double penetration, double travelled) {
        if (!Float.isFinite(damage) || damage <= 0 || damage > 160 || !Double.isFinite(penetration)
              || penetration < 0 || penetration > 1 || !Double.isFinite(travelled) || travelled < 0 || travelled > RANGE) {
            throw new IllegalArgumentException("Invalid electromagnetic projectile snapshot");
        }
    }

    private static boolean finite(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }
}
