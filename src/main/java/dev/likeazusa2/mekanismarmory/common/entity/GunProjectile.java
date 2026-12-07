package dev.likeazusa2.mekanismarmory.common.entity;

import dev.likeazusa2.mekanismarmory.common.gun.GunCollision;
import dev.likeazusa2.mekanismarmory.common.gun.GunCorrosion;
import dev.likeazusa2.mekanismarmory.common.gun.GunDamage;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunEntities;
import java.util.ArrayList;
import java.util.List;
import dev.likeazusa2.mekanismarmory.common.gun.GunImpact;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.EventHooks;
import org.jetbrains.annotations.Nullable;

/**
 * Fast swept projectile for the three physical rifle modes; old acid entities remain readable for save compatibility.
 *
 * <p>The projectile is a plain {@link Projectile} with a <b>finite</b> mode-specific speed and gravity, so
 * a round really travels and drops over its flight. Its collision is not based on the movement vector of its box: every
 * server tick it traces the welded segment from its current position to the position it is going to reach this tick and
 * resolves the nearest block or entity hit of that segment, so even the fastest round can not tunnel through a wall or a
 * thin target. The flight is clamped to the range that was snapshotted at launch; a round that reaches the end of its range,
 * a collision or unloaded terrain is discarded, and no chunk is ever forced to load.
 *
 * <p>All outgoing parameters are snapshotted when the shot is created: the mode, the damage, the armor penetration, the
 * blast radius, the acid corrosion, the range and the owner. Changing a module, the mode or the magazine after the shot
 * therefore never changes a round that is already in the air. The complete snapshot is saved to NBT and synchronised through
 * {@code SynchedEntityData}, so the renderer and every client-side copy hold the same values the server launched.
 *
 * <p>The hit path never uses a melee context: hits are native hits of this mod's own, non-melee damage types with the
 * projectile as direct entity and the shooter as causing entity. A multipart target is hit through the actual part (so the
 * native dragon forwarding runs) and is counted once per shot by its root.
 */
public class GunProjectile extends Projectile {

    /**
     * Mode of the shot; also the visual family of the round.
     */
    private static final EntityDataAccessor<Byte> DATA_MODE = SynchedEntityData.defineId(GunProjectile.class,
          EntityDataSerializers.BYTE);

    /**
     * Damage of the shot before any reduction.
     */
    private static final EntityDataAccessor<Float> DATA_DAMAGE = SynchedEntityData.defineId(GunProjectile.class,
          EntityDataSerializers.FLOAT);

    /**
     * Blast radius of an explosive round in blocks; zero for the other modes.
     */
    private static final EntityDataAccessor<Float> DATA_BLAST_RADIUS = SynchedEntityData.defineId(GunProjectile.class,
          EntityDataSerializers.FLOAT);

    /**
     * Acid corrosion in armor points; zero for the other modes.
     */
    private static final EntityDataAccessor<Integer> DATA_CORROSION = SynchedEntityData.defineId(GunProjectile.class,
          EntityDataSerializers.INT);

    /**
     * Armor penetration fraction of this shot; synced so every client holds the complete launch snapshot.
     */
    private static final EntityDataAccessor<Float> DATA_PENETRATION = SynchedEntityData.defineId(GunProjectile.class,
          EntityDataSerializers.FLOAT);

    /**
     * Maximum flight length of this shot; synced so every client holds the complete launch snapshot.
     */
    private static final EntityDataAccessor<Float> DATA_RANGE = SynchedEntityData.defineId(GunProjectile.class,
          EntityDataSerializers.FLOAT);

    /**
     * Launch speed of a round in blocks per tick.
     */
    public static final double SPEED = 40.0D;

    /**
     * Gravity of a round in blocks per tick squared.
     */
    public static final double GRAVITY = 0.005D;

    /**
     * Fallback maximum integrated flight length of physical ammunition, in blocks.
     */
    public static final double FALLBACK_RANGE = 96.0D;

    /**
     * Lifetime safety net in ticks; a round that never collides is discarded at the latest here.
     */
    private static final int MAX_LIFETIME = 200;

    /**
     * Armor penetration fraction of this shot; the authoritative server value, also mirrored into
     * {@link #DATA_PENETRATION}.
     */
    private double penetration;

    /**
     * Maximum flight length of this shot in blocks; the authoritative server value, also mirrored into {@link #DATA_RANGE}.
     */
    private double range = FALLBACK_RANGE;

    /**
     * Flight length this round already travelled.
     */
    private double travelled;

    /**
     * Roots that this round already hit, so a multipart target is hit once per shot.
     */
    private final List<Entity> hitRoots = new ArrayList<>();

    /**
     * Whether this round already applied its impact and is only waiting for removal.
     */
    private boolean impacted;
    private long shotId;

    /**
     * Whether the launch parameters were applied at least once.
     */
    private boolean launched;

    /**
     * Creates an empty projectile for the entity factory.
     *
     * @param type  entity type
     * @param level level of the projectile
     */
    public GunProjectile(EntityType<? extends GunProjectile> type, Level level) {
        super(type, level);
        this.setNoGravity(true);
    }

    /**
     * Creates a projectile of the rifle.
     *
     * <p>The returned entity is fully configured but <b>not</b> added to the level: the caller observes the result of
     * {@link Level#addFreshEntity(Entity)} and rolls its own bookkeeping back when the spawn is refused. The round starts at
     * the server-resolved muzzle, converges toward the server sight line and snapshots every outgoing parameter.
     *
     * @param level       server level of the shot
     * @param owner       shooter
     * @param mode        firing mode of the shot
     * @param damage      damage before any reduction
     * @param penetration armor penetration fraction in {@code [0, 1]}; kept but only applied to kinetic and acid hits
     * @param blastRadius explosive blast radius in blocks; zero disables the splash
     * @param corrosion   acid corrosion in armor points; zero disables the corrosion
     * @param range       maximum flight length in blocks
     */
    public static GunProjectile create(ServerLevel level, ServerPlayer owner, GunMode mode, float damage, double penetration,
          float blastRadius, int corrosion, double range) {
        GunProjectile projectile = new GunProjectile(ArmoryGunEntities.PROJECTILE.get(), level);
        projectile.configure(owner, mode, damage, penetration, blastRadius, corrosion, range);
        return projectile;
    }

    /**
     * Applies the launch snapshot of a shot.
     */
    private void configure(ServerPlayer owner, GunMode mode, float damage, double penetration, float blastRadius, int corrosion,
          double range) {
        this.setOwner(owner);
        GunMode fireMode = mode == null ? GunMode.LASER : mode;
        this.entityData.set(DATA_MODE, (byte) fireMode.ordinal());
        this.entityData.set(DATA_DAMAGE, Math.max(0.0F, damage));
        this.entityData.set(DATA_BLAST_RADIUS, Math.max(0.0F, blastRadius));
        this.entityData.set(DATA_CORROSION, Math.max(0, corrosion));
        this.penetration = Double.isFinite(penetration) ? Mth.clamp(penetration, 0.0D, 1.0D) : 0.0D;
        this.range = Double.isFinite(range) && range > 0.0D ? range : FALLBACK_RANGE;
        this.entityData.set(DATA_PENETRATION, (float) this.penetration);
        this.entityData.set(DATA_RANGE, (float) this.range);
        WeaponMuzzle.Launch launch = WeaponMuzzle.resolve(owner, WeaponMuzzle.Kind.RIFLE, this.range);
        Vec3 motion = launch.direction().scale(speed(fireMode));
        this.setPos(launch.origin());
        this.setDeltaMovement(motion);
        float horizontal = (float) motion.horizontalDistance();
        this.setYRot((float) (Mth.atan2(motion.x, motion.z) * 180.0F / (float) Math.PI));
        this.setXRot((float) (Mth.atan2(motion.y, horizontal) * 180.0F / (float) Math.PI));
        this.yRotO = this.getYRot();
        this.xRotO = this.getXRot();
        this.setNoGravity(!hasGravity(fireMode));
        this.launched = true;
        this.travelled = 0.0D;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        //Projectile does not override the abstract Entity.defineSynchedData, so there is nothing to delegate to; only this
        //projectile's own synced fields are registered here
        builder.define(DATA_MODE, (byte) GunMode.NORMAL.ordinal());
        builder.define(DATA_DAMAGE, 0.0F);
        builder.define(DATA_BLAST_RADIUS, 0.0F);
        builder.define(DATA_CORROSION, 0);
        builder.define(DATA_PENETRATION, 0.0F);
        builder.define(DATA_RANGE, (float) FALLBACK_RANGE);
    }

    /**
     * {@return the firing mode of this shot}, read from the synchronised data so the client renderer knows it immediately.
     */
    public GunMode getMode() {
        int ordinal = this.entityData.get(DATA_MODE) & 0xFF;
        GunMode[] modes = GunMode.values();
        return ordinal < modes.length ? modes[ordinal] : GunMode.NORMAL;
    }

    /**
     * {@return the snapshot damage of this round}.
     */
    public float getDamage() {
        return this.entityData.get(DATA_DAMAGE);
    }

    /**
     * {@return the snapshot armor penetration of this round in {@code [0, 1]}, synchronised to every client; the server is
     *         still the only side that applies it}.
     */
    public double getPenetration() {
        return this.entityData.get(DATA_PENETRATION);
    }

    /**
     * {@return the snapshot blast radius of this round in blocks}.
     */
    public float getBlastRadius() {
        return this.entityData.get(DATA_BLAST_RADIUS);
    }

    /**
     * {@return the snapshot acid corrosion of this round in armor points}.
     */
    public int getCorrosion() {
        return this.entityData.get(DATA_CORROSION);
    }

    /**
     * {@return the maximum flight length of this round in blocks, synchronised to every client}.
     */
    public double getRange() {
        return this.entityData.get(DATA_RANGE);
    }

    /**
     * {@return the flight length this round already travelled in blocks}.
     */
    public double getTravelled() {
        return this.travelled;
    }

    /**
     * {@return whether this round already applied its impact and is waiting for removal}.
     */
    public boolean hasImpacted() {
        return this.impacted;
    }

    /**
     * {@return whether the mode of a round is affected by gravity}.
     *
     * @param mode firing mode
     */
    public static boolean hasGravity(GunMode mode) {
        return mode == GunMode.NORMAL || mode == GunMode.ARMOR_PIERCING || mode == GunMode.EXPLOSIVE || mode == GunMode.ACID;
    }

    public static double speed(GunMode mode) {
        return switch (mode) { case ARMOR_PIERCING -> 48; case EXPLOSIVE -> 24; case ACID -> 4; default -> SPEED; };
    }

    public static double gravity(GunMode mode) {
        return switch (mode) { case ARMOR_PIERCING -> 0.003; case EXPLOSIVE -> 0.010; case ACID -> 0; default -> GRAVITY; };
    }

    public long getShotId() { return shotId; }
    public void setShotId(long id) { shotId = id; }

    @Override
    public void tick() {
        if (this.impacted) {
            this.discard();
            return;
        }
        if (!this.launched) {
            //A restored round that was saved in the air: restart the snapshot from the saved state without re-snapping owner or
            //parameters
            this.launched = true;
            this.setNoGravity(!hasGravity(getMode()));
        }
        super.tick();
        if (this.level().isClientSide()) {
            this.clientTick();
            return;
        }
        if (this.tickCount > MAX_LIFETIME) {
            this.discard();
            return;
        }
        Vec3 motion = this.getDeltaMovement();
        if (hasGravity(getMode())) {
            motion = motion.add(0.0D, -gravity(getMode()), 0.0D);
        }
        Vec3 previous = this.position();
        double remaining = this.range - this.travelled;
        if (remaining <= 1.0E-6D) {
            //The range is exhausted exactly here: no further movement and no collision beyond the range
            this.discard();
            return;
        }
        Vec3 next = previous.add(motion);
        double step = motion.length();
        if (step > remaining) {
            //Clamp the final step to the remaining range, so a round never travels past its snapshot range
            next = previous.add(motion.scale(remaining / step));
            step = remaining;
        }
        this.setDeltaMovement(motion);
        HitResult hit = GunCollision.trace(this.level(), previous, next, this.getOwner(), GunCollision.DEFAULT_INFLATION);
        Vec3 hitPoint = hit.getLocation();
        if (hit.getType() != HitResult.Type.MISS) {
            this.travelled += previous.distanceTo(hitPoint);
            this.setPos(hitPoint.x, hitPoint.y, hitPoint.z);
            this.onImpact(hit);
            return;
        }
        if (hitPoint.distanceToSqr(next) > 1.0E-8D) {
            //The authoritative miss was truncated at the first unloaded chunk boundary (or at the start of an unloaded
            //segment). The round is discarded exactly there, even when the originally desired endpoint lies in a loaded chunk
            //on the other side of the unloaded gap; nothing beyond the boundary is scanned or hit.
            this.travelled += previous.distanceTo(hitPoint);
            this.setPos(hitPoint.x, hitPoint.y, hitPoint.z);
            this.discard();
            return;
        }
        this.travelled += step;
        this.setPos(next.x, next.y, next.z);
        this.updateRotation(motion);
        if (this.travelled >= this.range - 1.0E-6D) {
            //The range is exhausted: the round ends silently at the last point inside its range
            this.discard();
            return;
        }
    }

    /**
     * Client side tick: only updates the rotation of the round from the synchronised motion; no server logic runs here.
     */
    private void clientTick() {
        Vec3 motion = this.getDeltaMovement();
        if (hasGravity(getMode())) {
            this.setDeltaMovement(motion.add(0.0D, -gravity(getMode()), 0.0D));
        }
        this.updateRotation(this.getDeltaMovement());
    }

    /**
     * Points the round along its motion, using the native projectile rotation interpolation.
     */
    private void updateRotation(Vec3 motion) {
        double horizontal = motion.horizontalDistance();
        this.setXRot(lerpRotation(this.xRotO, (float) (Mth.atan2(motion.y, horizontal) * 180.0F / (float) Math.PI)));
        this.setYRot(lerpRotation(this.yRotO, (float) (Mth.atan2(motion.x, motion.z) * 180.0F / (float) Math.PI)));
    }

    /**
     * Handles the impact of a round.
     *
     * <p>The native projectile impact event of NeoForge is posted first. A listener that vetoes the impact deflects the
     * round instead of damaging: the round is discarded without any effect and without refunding anything (a miss is paid).
     */
    private void onImpact(HitResult hit) {
        if (!(this.level() instanceof ServerLevel serverLevel)) {
            this.discard();
            return;
        }
        if (EventHooks.onProjectileImpact(this, hit)) {
            //A listener vetoed the impact: the round is consumed by the deflection and deals nothing
            GunImpact.send(this, hit, false);
            this.discard();
            return;
        }
        this.hitRoots.clear();
        this.impacted = true;
        Entity owner = this.getOwner();
        boolean accepted = false;
        if (hit instanceof EntityHitResult entityHit) {
            accepted = this.hitEntity(serverLevel, owner, entityHit);
        } else if (hit instanceof BlockHitResult blockHit) {
            this.hitBlock(serverLevel, owner, blockHit);
            accepted = true;
        }
        GunImpact.send(this, hit, accepted);
        this.discard();
    }

    /**
     * Applies the effect of a round on an entity and then, for an explosive round, its blast.
     *
     * <p>A multipart hit is counted once per shot through {@link GunCollision#root(Entity)} but is always applied to the exact
     * hit part, so a dragon head keeps its native forwarding. Acid damage and corrosion are independent: a round may corrode
     * with zero damage or deal damage with zero corrosion.
     */
    private boolean hitEntity(ServerLevel level, @Nullable Entity owner, EntityHitResult hit) {
        GunMode mode = getMode();
        Entity target = hit.getEntity();
        Entity root = GunCollision.root(target);
        LivingEntity living = root instanceof LivingEntity r ? r : target instanceof LivingEntity l ? l : null;
        if (mode == GunMode.EXPLOSIVE) {
            return GunDamage.explode(level, this, owner, hit.getLocation(), GunDamage.splashDamage(getDamage()),
                  getBlastRadius(), target, getDamage());
        }
        if (living == null || !GunDamage.canHit(owner, living) || !markHit(root)) return false;
        if (mode == GunMode.ACID) {
            applyAcidHit(owner, target, living);
            return GunCorrosion.remainingTicks(living) > 0;
        }
        DamageSource source = GunDamage.sourceFor(this, mode);
        return source != null && GunDamage.hurt(target, source, getDamage(), penetration);
    }

    /**
     * Applies the acid spray of a round: one native acid hit with the snapshot damage (zero is a valid native hit for the
     * corrosion-only path), followed by the corrosion only when that native hit was really accepted.
     *
     * <p>Because the corrosion is gated on the return value of {@link GunDamage#hurt(Entity, DamageSource, float, double)} it
     * can never be applied through a cancelled hit, a fully blocked shield, the native hurt interval or a protected target.
     * A zero damage hit is not replaced by a tiny fake damage and no timer is cleared; the native interval decides exactly as
     * it does for any other hit.
     *
     * <p>A zero damage hit never reaches the vanilla shield stage, because vanilla only posts the shield block for an incoming
     * amount greater than zero. The correctly oriented, native shield is therefore evaluated here <b>before</b> the hit, with
     * the native rule itself: {@link LivingEntity#isDamageSourceBlocked(DamageSource)} is exactly the predicate the native
     * shield stage would use - it requires the target to be blocking, rejects a {@code bypasses_shield} source and compares the
     * source position with the head rotation of the target. When it reports a block, the corrosion is not applied and no hit is
     * performed at all - so nothing is cancelled, no hurt interval is started or cleared, no shield durability is worn and no
     * fake damage is dealt. A shield facing away, a hit from behind the shield, no shield and a non blocking target all fall
     * through to the ordinary native hit below.
     */
    private void applyAcidHit(@Nullable Entity owner, Entity target, LivingEntity living) {
        float damage = this.getDamage();
        int corrosion = this.getCorrosion();
        if (damage <= 0.0F && corrosion <= 0) {
            return;
        }
        if (living == null || !GunDamage.canHit(owner, living)) {
            return;
        }
        DamageSource source = GunDamage.acidSource(this);
        if (source == null) {
            return;
        }
        if (damage > 0.0F) {
            //A positive hit runs the whole native pipeline once, the shield stage included
            if (GunDamage.hurt(target, source, damage, this.penetration) && corrosion > 0) {
                GunCorrosion.apply(living, corrosion);
            }
            return;
        }
        if (living.isDamageSourceBlocked(source)) {
            //The native facing check of a correctly oriented shield rejects the corrosion-only spray. Nothing happens: no
            //health damage, no corrosion, no shield wear, no cancelled hit and no touched hurt interval.
            return;
        }
        //Explicit zero accepted path: LivingEntity.hurt(source, 0) returns true on an eligible new hit, applies no health
        //damage and honours the native hurt interval. It is exactly the real hit path, not a forced fake damage. A player
        //target is the one native exception (Player.hurt rejects a zero amount before super.hurt); GunDamage.hurt keeps that
        //exact case in the native pipeline with a sentinel that PlayerZeroAcidHurtMixin restores to 0.0F at LivingEntity.hurt
        //entry, so the corrosion of an unprotected survival player is applied without any fake damage.
        if (GunDamage.hurt(target, source, 0.0F, 0.0D) && corrosion > 0) {
            GunCorrosion.apply(living, corrosion);
        }
    }

    /**
     * Applies the blast of an explosive round at the collision point.
     */
    private void detonate(ServerLevel level, @Nullable Entity owner, Vec3 center) {
        float radius = this.getBlastRadius();
        if (!(radius > 0.0F)) {
            //A configured radius of zero disables only the splash; the direct hit was already applied
            return;
        }
        float splash = GunDamage.splashDamage(this.getDamage());
        GunDamage.explode(level, this, owner, center, splash, radius);
    }

    /**
     * Applies the effect of a round on a block: an explosive round detonates on the wall, every other round simply stops.
     */
    private void hitBlock(ServerLevel level, @Nullable Entity owner, BlockHitResult hit) {
        if (this.getMode() == GunMode.EXPLOSIVE) {
            this.detonate(level, owner, hit.getLocation());
        }
    }

    /**
     * {@return whether this round has not hit the given root yet}, and records the hit when it is new.
     */
    private boolean markHit(@Nullable Entity root) {
        Entity identity = root == null ? this : root;
        for (Entity entity : this.hitRoots) {
            if (entity == identity) {
                return false;
            }
        }
        this.hitRoots.add(identity);
        return true;
    }

    @Override
    protected void onHitEntity(EntityHitResult hit) {
        //All impact handling is performed by onImpact before the native hit callbacks would run; nothing is applied twice
    }

    @Override
    protected void onHitBlock(BlockHitResult hit) {
        //Native block interaction (TNT ignition, block projectile callbacks) is deliberately not triggered by a rifle round
    }

    @Override
    protected boolean canHitEntity(Entity entity) {
        return super.canHitEntity(entity) && GunDamage.canHit(this.getOwner(), entity);
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putByte("GunMode", (byte) this.getMode().ordinal());
        tag.putFloat("GunDamage", this.getDamage());
        tag.putDouble("GunPenetration", this.penetration);
        tag.putFloat("GunBlastRadius", this.getBlastRadius());
        tag.putInt("GunCorrosion", this.getCorrosion());
        tag.putDouble("GunRange", this.range);
        tag.putDouble("GunTravelled", this.travelled);
        tag.putBoolean("GunImpacted", this.impacted);
        tag.putLong("GunShotId", this.shotId);
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        int ordinal = tag.getByte("GunMode") & 0xFF;
        GunMode[] modes = GunMode.values();
        GunMode mode = ordinal < modes.length ? modes[ordinal] : GunMode.NORMAL;
        this.entityData.set(DATA_MODE, (byte) mode.ordinal());
        float damage = tag.getFloat("GunDamage");
        this.entityData.set(DATA_DAMAGE, Math.max(0.0F, damage));
        double storedPenetration = tag.getDouble("GunPenetration");
        this.penetration = Double.isFinite(storedPenetration) ? Mth.clamp(storedPenetration, 0.0D, 1.0D) : 0.0D;
        this.entityData.set(DATA_PENETRATION, (float) this.penetration);
        float radius = tag.getFloat("GunBlastRadius");
        this.entityData.set(DATA_BLAST_RADIUS, Math.max(0.0F, radius));
        this.entityData.set(DATA_CORROSION, Math.max(0, tag.getInt("GunCorrosion")));
        double storedRange = tag.getDouble("GunRange");
        this.range = Double.isFinite(storedRange) && storedRange > 0.0D ? storedRange : FALLBACK_RANGE;
        this.entityData.set(DATA_RANGE, (float) this.range);
        double storedTravelled = tag.getDouble("GunTravelled");
        this.travelled = Double.isFinite(storedTravelled) ? Math.max(0.0D, storedTravelled) : 0.0D;
        this.impacted = tag.getBoolean("GunImpacted");
        this.shotId = tag.getLong("GunShotId");
        //Entity.load clamps each vanilla Motion component to ten blocks/tick before calling this hook. Our real
        //24/40/48-block rounds need the original, bounded native vector rather than that clamped intermediate value.
        var motion = tag.getList("Motion", Tag.TAG_DOUBLE);
        if (motion.size() == 3) {
            Vec3 velocity = new Vec3(motion.getDouble(0), motion.getDouble(1), motion.getDouble(2));
            if (!Double.isFinite(velocity.x) || !Double.isFinite(velocity.y) || !Double.isFinite(velocity.z)
                  || velocity.lengthSqr() > 64 * 64) {
                throw new IllegalArgumentException("Invalid saved rifle velocity");
            }
            this.setDeltaMovement(velocity);
        }
    }

    /**
     * Keeps the server authoritative over the flight of a round: a client can never set the mode of a round.
     */
    @Override
    public void lerpMotion(double x, double y, double z) {
        super.lerpMotion(x, y, z);
    }

    /**
     * {@return the shooter of this round, or {@code null}}.
     */
    @Override
    @Nullable
    public Entity getOwner() {
        return super.getOwner();
    }

    /**
     * {@return the damage source this round would use on its own entity hit}, exposed for reports and tests.
     */
    @Nullable
    public DamageSource directSource() {
        return GunDamage.sourceFor(this, this.getMode());
    }
}
