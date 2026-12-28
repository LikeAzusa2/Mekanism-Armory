package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.GunProjectile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import mekanism.api.lasers.ILaserDissipation;
import mekanism.api.radiation.IRadiationManager;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.registries.MekanismDamageTypes;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.EnderDragonPart;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Impact handling of the rifle: kinetic and explosive projectile damage, the native laser beam and the radiation beam.
 *
 * <h2>Damage types</h2>
 * <p>The rifle never uses a melee context. Kinetic and armor piercing hits use {@code mekanismarmory:gun_kinetic}, the
 * blast uses {@code mekanismarmory:gun_explosive} and the acid corrosion hit uses {@code mekanismarmory:gun_acid}. All three
 * are custom, non-melee damage types of this mod, so no vanilla player-attack handling, no sword combat unit of this mod, no
 * weapon enchantment scaling and no attack cooldown interaction can ever trigger from a shot. The laser reuses the native
 * Mekanism laser type exactly like a native laser block. The radiation beam always feeds the native radiation manager; when a
 * laser-amplifier bonus is present, it also applies that bonus as one native laser damage hit on the same first collision.
 *
 * <h2>Armor penetration</h2>
 * <p>{@link #hurt(Entity, DamageSource, float, double)} registers one {@link DamageContainer.Reduction#ARMOR} modifier on the
 * incoming damage of exactly that hit and nothing else. The callback returns the incoming armor reduction multiplied by
 * {@code (1 - p)}, which is equivalent to
 * {@code afterArmor = raw - (raw - vanillaAfterArmor) * (1 - p)}: the native armor reduction is reduced by the penetrated
 * share, not the armor points. Therefore:
 * <ul>
 * <li>armor points and toughness are <b>never</b> scaled before the nonlinear vanilla formula - the vanilla reduction of the
 * real armor is computed first and only its result is multiplied;</li>
 * <li>only the container of that hit is corrected - no attribute is ever changed, no timer is touched and a later hit is
 * unaffected;</li>
 * <li>every other modifier (shield, resistance, protection, other mods, listeners that add their own modifier later) keeps
 * its own contribution;</li>
 * <li>a damage type that bypasses armor simply has a native armor reduction of zero, so the callback changes nothing.</li>
 * </ul>
 * The incoming damage event is never cancelled, no hurt interval is cleared and no timer is reset, so the native
 * pipeline applies normally except that trusted rifle sources skip only the cooldown check for their own hit.
 *
 * <h2>Laser attenuation</h2>
 * <p>The native Mekanism laser is <b>not</b> an armor bypassing damage type: {@code LivingEntity#actuallyHurt} computes
 * {@code getDamageAfterArmorAbsorb(source, container.getNewDamage())}, and that native method itself calls {@code hurtArmor}
 * and {@code CombatRules#getDamageAfterAbsorb} on the value it is given. Anything that only corrects the armor reduction
 * <em>after</em> that call has already worn the armor with the too large raw value. The dissipation/refraction share of the
 * worn armor is therefore applied by {@code GunLaserArmorMixin} <b>inside</b> that one native call, at the exact point where
 * the post-shield damage becomes the armor input: the delivered energy is reduced first and the native armor and toughness
 * reduction - including the native armor wear - then runs on the smaller value, in the native order. Shield blocking and
 * shield wear stay ahead of it, because the native shield stage runs before {@code actuallyHurt} is entered.
 *
 * <h2>Multipart targets</h2>
 * <p>A shot may report a part entity as its collision. The part is the entity that is hurt, which keeps the native dragon
 * behaviour ({@code EnderDragon#hurt(EnderDragonPart, DamageSource, float)}) intact and lets the part forwarding run the
 * ordinary living pipeline on the root. The penetration is scoped to the state of the root living entity, and the shot
 * bookkeeping deduplicates by root.
 */
public final class GunDamage {

    /**
     * Kinetic and armor piercing projectile damage type.
     */
    public static final ResourceKey<DamageType> KINETIC = ResourceKey.create(Registries.DAMAGE_TYPE,
          MekanismArmory.id("gun_kinetic"));

    /**
     * Explosive projectile damage type; the direct hit and the splash of a blast both use it.
     */
    public static final ResourceKey<DamageType> EXPLOSIVE = ResourceKey.create(Registries.DAMAGE_TYPE,
          MekanismArmory.id("gun_explosive"));

    /**
     * Acid spray damage type.
     */
    public static final ResourceKey<DamageType> ACID = ResourceKey.create(Registries.DAMAGE_TYPE,
          MekanismArmory.id("gun_acid"));
    public static final ResourceKey<DamageType> ACID_BURN = ResourceKey.create(Registries.DAMAGE_TYPE,
          MekanismArmory.id("gun_acid_burn"));

    /**
     * Ratio of the centre splash damage to the direct explosive damage of the same tier.
     */
    public static final float EXPLOSIVE_SPLASH_MULTIPLIER = 1.5F;

    private static final Logger LOGGER = LoggerFactory.getLogger("mekanismarmory/gun");

    private GunDamage() {
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Damage sources
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * {@return the damage source of a shot for its mode, or {@code null} when the damage type data is unavailable}.
     *
     * @param projectile fired projectile
     * @param mode       firing mode; {@link GunMode#EXPLOSIVE} selects the explosive type, {@link GunMode#ACID} the acid type,
     *                   every other mode the kinetic type
     */
    @Nullable
    public static DamageSource sourceFor(GunProjectile projectile, GunMode mode) {
        ResourceKey<DamageType> key = switch (mode) {
            case EXPLOSIVE -> EXPLOSIVE;
            case ACID -> ACID;
            default -> KINETIC;
        };
        return projectileSource(projectile, key);
    }

    /**
     * {@return the kinetic damage source of a projectile}.
     *
     * @param projectile fired projectile
     */
    @Nullable
    public static DamageSource kineticSource(GunProjectile projectile) {
        return projectileSource(projectile, KINETIC);
    }

    /**
     * {@return the explosive damage source of a projectile blast}.
     *
     * @param projectile fired projectile
     */
    @Nullable
    public static DamageSource explosiveSource(GunProjectile projectile) {
        return projectileSource(projectile, EXPLOSIVE);
    }

    /**
     * {@return the acid damage source of a spray hit}.
     *
     * @param projectile fired projectile
     */
    @Nullable
    public static DamageSource acidSource(GunProjectile projectile) {
        return projectileSource(projectile, ACID);
    }

    /**
     * {@return the projectile damage source for a concrete damage type, or {@code null} when the type is not registered}.
     *
     * <p>The projectile is the direct entity and the shooter is its causing entity, so the native pipeline attributes the
     * hit to the shooter exactly like an arrow: statistics, mob anger, kill credit and death messages all see the shooter.
     */
    @Nullable
    private static DamageSource projectileSource(GunProjectile projectile, ResourceKey<DamageType> key) {
        Holder<DamageType> holder = holder(projectile.level(), key);
        if (holder == null) {
            LOGGER.warn("Damage type {} is unavailable; the shot deals no damage", key.location());
            return null;
        }
        return new RifleDamageSource(holder, projectile, projectile.getOwner(), null, false);
    }

    @Nullable
    public static DamageSource acidStreamSource(Level level, @Nullable Entity owner, Vec3 origin) {
        Holder<DamageType> type = holder(level, ACID);
        return type == null ? null : new RifleDamageSource(type, owner, owner, origin, false);
    }

    @Nullable
    public static DamageSource acidBurnSource(Level level, @Nullable Entity owner, Vec3 origin) {
        Holder<DamageType> type = holder(level, ACID_BURN);
        return type == null ? null : new RifleDamageSource(type, owner, owner, origin, true);
    }

    /** Only sources constructed by the trusted rifle pipeline bypass the hurt interval, never other attacks. */
    private static final class RifleDamageSource extends DamageSource {
        private final boolean attachedBurn;

        private RifleDamageSource(Holder<DamageType> type, @Nullable Entity direct, @Nullable Entity owner,
              @Nullable Vec3 origin, boolean attachedBurn) {
            super(type, direct, owner, origin);
            this.attachedBurn = attachedBurn;
        }

        @Override public boolean is(TagKey<DamageType> tag) {
            return tag == DamageTypeTags.BYPASSES_COOLDOWN
                  || attachedBurn && (tag == DamageTypeTags.BYPASSES_SHIELD || tag == DamageTypeTags.NO_KNOCKBACK
                  || tag == DamageTypeTags.NO_IMPACT) || super.is(tag);
        }
    }

    /**
     * {@return the registry holder of a damage type, or {@code null} when the client/server does not know it}.
     */
    @Nullable
    private static Holder<DamageType> holder(Level level, ResourceKey<DamageType> key) {
        return level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolder(key).orElse(null);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Kinetic and acid hits with optional armor penetration
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Applies one native hit with an optional armor penetration.
     *
     * <p>Only this hit is affected: the armor stage of its own damage container is reduced by the penetrated share, everything
     * else runs natively. The hit interval of the target is not touched, nothing is cleared and no attribute is modified.
     *
     * <p>An amount of exactly zero is a valid native hit for the corrosion-only acid path: the native living hurt method
     * accepts it on an otherwise eligible new hit, applies no health damage and still honours the native hurt interval. A
     * negative or non-finite amount is rejected.
     *
     * <p>A zero amount on a {@link Player} is the one native exception: the pinned {@code Player#hurt} ends with
     * {@code p_36155_ == 0.0F ? false : super.hurt(...)}, so a zero-damage hit of a survival player is rejected before the
     * native {@code LivingEntity#hurt} pipeline (incoming event, shield stage, hurt interval) can run. To keep the native
     * pipeline for that exact case, the hit is performed with {@link #ZERO_ACID_SENTINEL} - a tiny positive amount that only
     * exists to pass the earlier {@code Player} guard - and a {@link ZeroAcidHit} marker of this thread. The
     * {@code PlayerZeroAcidHurtMixin} restores the amount to exactly {@code 0.0F} at the entry of {@code LivingEntity#hurt},
     * before any damage container or event is created, so nothing downstream ever observes the sentinel and no health damage
     * is ever dealt. Every other target keeps the plain native zero hit.
     *
     * @param target      entity to hurt; may be a part entity, whose own native forwarding is then used
     * @param source      damage source of the hit
     * @param amount      raw damage before any reduction, zero allowed
     * @param penetration armor penetration fraction in {@code [0, 1]}; {@code 0} is a plain native hit
     *
     * @return the native result of the hit
     */
    public static boolean hurt(Entity target, DamageSource source, float amount, double penetration) {
        if (target == null || source == null || target.level().isClientSide() || !(amount >= 0.0F)
              || !Float.isFinite(amount)) {
            return false;
        }
        double fraction = clampFraction(penetration);
        LivingEntity living = rootLiving(target);
        if (amount == 0.0F && living instanceof Player) {
            //Zero-damage hit of a player: only the sentinel passes the earlier Player guard; the LivingEntity.hurt mixin
            //restores it to 0.0F before any event, so this is still a real, native zero hit and never a fake damage
            ZeroAcidHit marker = new ZeroAcidHit(target, living, source);
            try {
                return performHit(target, source, ZERO_ACID_SENTINEL);
            } finally {
                marker.close();
            }
        }
        if (living == null || fraction <= 0.0D) {
            return performHit(target, source, amount);
        }
        PenetrationHit hit = new PenetrationHit(target, living, source, (float) fraction);
        try {
            return performHit(target, source, amount);
        } finally {
            hit.close();
        }
    }

    /**
     * Sentinel amount used only to pass the earlier {@code Player#hurt} zero-damage guard for a corrosion-only acid hit.
     *
     * <p>The value is deliberately tiny and positive so that {@code Player#hurt} takes its {@code super.hurt} branch; it is
     * restored to exactly {@code 0.0F} at the entry of {@code LivingEntity#hurt} by {@code PlayerZeroAcidHurtMixin} before any
     * damage container, incoming event or shield stage exists, so no health damage and no reduction ever sees it. The acid
     * damage type uses {@code scaling: "never"}, so the native difficulty scaling of {@code Player#hurt} passes it through
     * unchanged.
     */
    public static final float ZERO_ACID_SENTINEL = 1.0E-7F;

    /**
     * {@return the amount a running zero-damage player acid hit must be restored to at {@code LivingEntity#hurt}, or the given
     *         amount when this exact entity and source are not the target of a running zero-damage player acid hit}.
     *
     * <p>Called by {@code dev.likeazusa2.mekanismarmory.mixin.PlayerZeroAcidHurtMixin} at the very entry of the native
     * {@code LivingEntity#hurt}, before the damage container is pushed and before any event is posted. It only rewrites the
     * exact {@link #ZERO_ACID_SENTINEL} of a matching running {@link ZeroAcidHit}; every other amount, target and source keeps
     * its value bit for bit, so no unrelated hit is ever touched.
     *
     * @param entity native target of the hurt call
     * @param source native damage source of the hurt call
     * @param amount native amount the hurt call was invoked with
     */
    public static float zeroAcidAmount(LivingEntity entity, DamageSource source, float amount) {
        if (amount != ZERO_ACID_SENTINEL) {
            return amount;
        }
        return ZeroAcidHit.current(entity, source) != null ? 0.0F : amount;
    }

    /**
     * One running zero-damage player acid hit.
     *
     * <p>Instances are kept in a small per-thread stack, because the native damage pipeline is re-entrant. Only the exact
     * target and source identity of a running entry is recognised, and the stack is searched from the innermost entry, so a
     * nested hit can never borrow the marker of an outer one. The marker exists only for the duration of the single
     * {@code target.hurt(source, ZERO_ACID_SENTINEL)} call and is always removed in the {@code finally}.
     */
    private static final class ZeroAcidHit {

        private static final ThreadLocal<ArrayList<ZeroAcidHit>> ACTIVE = ThreadLocal.withInitial(ArrayList::new);

        private final Entity target;
        private final LivingEntity living;
        private final DamageSource source;
        private boolean closed;

        private ZeroAcidHit(Entity target, LivingEntity living, DamageSource source) {
            this.target = target;
            this.living = living;
            this.source = source;
            ACTIVE.get().add(this);
        }

        private void close() {
            if (closed) {
                return;
            }
            closed = true;
            ArrayList<ZeroAcidHit> stack = ACTIVE.get();
            stack.remove(this);
            if (stack.isEmpty()) {
                ACTIVE.remove();
            }
        }

        /**
         * {@return the running zero-damage player acid hit of this exact entity and source, or {@code null}}.
         */
        @Nullable
        private static ZeroAcidHit current(LivingEntity entity, DamageSource source) {
            ArrayList<ZeroAcidHit> stack = ACTIVE.get();
            for (int i = stack.size() - 1; i >= 0; i--) {
                ZeroAcidHit hit = stack.get(i);
                if (hit.source == source && (hit.living == entity || hit.target == entity)) {
                    return hit;
                }
            }
            return null;
        }
    }

    /**
     * {@return the fraction clamped to {@code [0, 1]}, with a non finite value treated as no penetration}.
     */
    private static double clampFraction(double penetration) {
        if (!Double.isFinite(penetration)) {
            return 0.0D;
        }
        return Math.max(0.0D, Math.min(1.0D, penetration));
    }

    /**
     * Performs exactly one native hurt call on the actual hit target.
     *
     * <p>The call is never replaced by the root: a part entity is hurt through its own overridden native method, which is what
     * forwards a dragon hit to {@code EnderDragon#hurt(EnderDragonPart, DamageSource, float)} and preserves the head hit,
     * phase handling and {@code reallyHurt} pipeline. This is the only hurt call of the projectile damage path, which is what
     * allows the registered penetration to be bound to the container of exactly this call.
     */
    private static boolean performHit(Entity target, DamageSource source, float amount) {
        LivingEntity root = rootLiving(target);
        if (!(root instanceof EnderDragon)) return target.hurt(source, amount);
        // EnderDragon.hurt(part, ...) returns true even when reallyHurt's native pipeline was cancelled.
        // Observe that exact forwarded call rather than inferring acceptance from damage or the part's return.
        NativeHit hit = new NativeHit(root, source);
        try {
            return target.hurt(source, amount) && hit.accepted;
        } finally {
            hit.close();
        }
    }

    /** Claimed once at the matching LivingEntity.hurt entry; re-entrant hits cannot claim the outer result. */
    @Nullable
    public static NativeHit claimNativeHit(LivingEntity living, DamageSource source) {
        ArrayList<NativeHit> stack = NativeHit.ACTIVE.get();
        if (stack == null || stack.isEmpty()) return null;
        NativeHit hit = stack.getLast();
        if (hit.claimed || hit.living != living || hit.source != source) return null;
        hit.claimed = true;
        return hit;
    }

    /** Only a running rifle hit of a native dragon needs this return-value forwarding bridge. */
    public static final class NativeHit {
        private static final ThreadLocal<ArrayList<NativeHit>> ACTIVE = new ThreadLocal<>();
        private final LivingEntity living;
        private final DamageSource source;
        private boolean claimed;
        private boolean accepted;

        private NativeHit(LivingEntity living, DamageSource source) {
            this.living = living; this.source = source;
            ArrayList<NativeHit> stack = ACTIVE.get();
            if (stack == null) { stack = new ArrayList<>(); ACTIVE.set(stack); }
            stack.add(this);
        }

        public void complete(boolean result) { accepted = result; }

        private void close() {
            ArrayList<NativeHit> stack = ACTIVE.get();
            stack.remove(this);
            if (stack.isEmpty()) ACTIVE.remove();
        }
    }

    /**
     * {@return the living entity whose armor is the relevant one for this target, or {@code null}}.
     *
     * <p>A part entity reports the root living entity, which is what its own native forwarding ultimately hurts; every
     * other living entity reports itself.
     */
    @Nullable
    private static LivingEntity rootLiving(Entity target) {
        if (target instanceof LivingEntity living) {
            return living;
        }
        Entity root = GunCollision.root(target);
        return root instanceof LivingEntity living ? living : null;
    }

    /**
     * One running hit and the penetration it registered.
     *
     * <p>Instances are kept in a small per-thread stack, because the native damage pipeline is re-entrant (a damage handler
     * may hurt another entity). Only the container of the exact target and source of a running entry is modified, and the
     * stack is searched from the innermost entry, so a nested hit can never use the penetration of an outer one.
     */
    private static final class PenetrationHit {

        private static final ThreadLocal<ArrayList<PenetrationHit>> ACTIVE = ThreadLocal.withInitial(ArrayList::new);

        private final Entity target;
        private final LivingEntity living;
        private final DamageSource source;
        private final float fraction;
        private boolean closed;

        private PenetrationHit(Entity target, LivingEntity living, DamageSource source, float fraction) {
            this.target = target;
            this.living = living;
            this.source = source;
            this.fraction = fraction;
            ACTIVE.get().add(this);
        }

        /**
         * Registers the armor modifier on the container of this hit, when the container really belongs to it.
         */
        private void attach(DamageContainer container) {
            if (closed || fraction <= 0.0F) {
                return;
            }
            container.addModifier(DamageContainer.Reduction.ARMOR, this::modifyArmorReduction);
        }

        /**
         * {@return the incoming native armor reduction multiplied by the non-penetrated share}.
         *
         * <p>This is exactly the required callback: {@code incomingReduction * (1 - p)}. The {@code incomingReduction} is the
         * reduction the native armor stage computed from the real armor points and toughness (plus any preceding modifier), so
         * the nonlinear vanilla formula is already finished. Scaling its result is therefore equivalent to
         * {@code raw - (raw - vanillaAfterArmor) * (1 - p)} and never scales armor points before the formula. Nothing else is
         * changed: no attribute, no timer, no enchantment and no resistance.
         */
        private float modifyArmorReduction(DamageContainer container, float reduction) {
            if (closed || fraction <= 0.0F) {
                return reduction;
            }
            return reduction * (1.0F - fraction);
        }

        private void close() {
            if (closed) {
                return;
            }
            closed = true;
            ArrayList<PenetrationHit> stack = ACTIVE.get();
            stack.remove(this);
            if (stack.isEmpty()) {
                ACTIVE.remove();
            }
        }

        /**
         * {@return the penetration that is running for this exact target and source, or {@code null}}.
         */
        @Nullable
        private static PenetrationHit current(Entity entity, DamageSource source) {
            ArrayList<PenetrationHit> stack = ACTIVE.get();
            for (int i = stack.size() - 1; i >= 0; i--) {
                PenetrationHit hit = stack.get(i);
                if (hit.source == source && (hit.target == entity || hit.living == entity)) {
                    return hit;
                }
            }
            return null;
        }
    }

    /**
     * Registers the exact-hit modifiers of a running rifle hit on the incoming damage container of exactly that hit.
     *
     * <p>This is called by the event subscriber during the incoming damage event of the very hit that
     * {@link #hurt(Entity, DamageSource, float, double)} or the laser performs, so the running hit and the container match by
     * living root and source identity. A hit of another entity, a hit of another source and a hit that was already finished
     * never find a running entry and keep their normal reductions.
     */
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (event.isCanceled()) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide()) {
            return;
        }
        PenetrationHit penetration = PenetrationHit.current(entity, event.getSource());
        if (penetration != null) {
            penetration.attach(event.getContainer());
        }
        //A rifle laser hit binds its container here so the native armor input of exactly this hit can be reduced later; no
        //reduction callback is added, the native armor stage keeps its own share
        LaserHit laser = LaserHit.current(entity, event.getSource());
        if (laser != null) {
            laser.attach(event.getContainer());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Eligibility
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * {@return whether an owner may hit this target with a rifle effect}.
     *
     * <p>The order follows the native protection rules: the owner itself and everything riding it are out, spectator,
     * creative and invulnerable players are out, and two players additionally need the server side player versus player
     * switch plus a mutual {@code canHarmPlayer}, which is the native friendly fire and duelling rule. Team mates are
     * deliberately <b>not</b> excluded here, because a direct projectile or beam hit of a player follows the team friendly
     * fire setting exactly like an arrow; only the explosive splash filters teams unconditionally.
     *
     * @param owner  shooter, may be {@code null} for an unowned source
     * @param target entity that may be hit
     */
    public static boolean canHit(@Nullable Entity owner, Entity target) {
        if (target == null || target.isRemoved()) {
            return false;
        }
        Entity root = GunCollision.root(target);
        LivingEntity living = root instanceof LivingEntity rootLiving ? rootLiving
              : target instanceof LivingEntity direct ? direct : null;
        if (living == null) {
            //Only a living entity (or a part of one) is a valid rifle target; another collided entity is never damaged
            return false;
        }
        if (owner != null && (target == owner || root == owner || target.isPassengerOfSameVehicle(owner)
              || root != null && root.isPassengerOfSameVehicle(owner))) {
            return false;
        }
        if (living instanceof Player player) {
            if (player.isSpectator() || player.isCreative() || player.getAbilities().invulnerable) {
                return false;
            }
            if (owner instanceof Player shooter && shooter != player) {
                MinecraftServer server = player.level().getServer();
                if (server != null && !server.isPvpAllowed()) {
                    return false;
                }
                return shooter.canHarmPlayer(player) && player.canHarmPlayer(shooter);
            }
            return true;
        }
        return living.isAlive() && !living.isDeadOrDying();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Explosion
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Applies a root-deduplicated rifle blast.
     *
     * <p>The blast deals no terrain damage and creates no explosion entity and no fire: it only distributes {@code damage} to
     * the living roots in range, falling off linearly to zero at {@code radius}. Rules:
     * <ul>
     * <li>every living root is hit at most once, however many of its parts are in range;</li>
     * <li>the loaded world blocks the blast: a victim is only hit when the segment from the centre to its centre reaches it
     * without a block in between, and a chunk that is not loaded is never assumed to be clear;</li>
     * <li>the direct target is included, with direct and visible splash shares merged by their maximum before a single
     * native hurt call; every real multipart surface is evaluated before root deduplication;</li>
     * <li>self, creative, spectator, the server side PvP switch, the team relation and the ownership of pets are honoured
     * exactly like a native explosion, and no friendly fire setting of a team re-admits a team mate.</li>
     * </ul>
     *
     * @param level  level of the blast
     * @param direct entity that is the direct entity of the blast source, normally the projectile
     * @param owner  shooter that receives the attribution, may be {@code null}
     * @param center centre of the blast
     * @param damage centre damage before falloff
     * @param radius blast radius in blocks; zero or less disables the splash completely
     */
    public static void explode(ServerLevel level, Entity direct, @Nullable Entity owner, Vec3 center, float damage, double radius) {
        explode(level, direct, owner, center, damage, radius, null, 0);
    }

    /** Merge direct impact and splash by root, so bypassing cooldown never accidentally adds both hits. */
    public static boolean explode(ServerLevel level, Entity direct, @Nullable Entity owner, Vec3 center, float damage,
          double radius, @Nullable Entity directVictim, float directDamage) {
        if (level == null || center == null) return false;
        Map<LivingEntity, BlastVictim> byRoot = new HashMap<>();
        if (damage > 0 && radius > 0) {
            var multipartRoots = new HashSet<Entity>();
            for (PartEntity<?> part : level.getPartEntities()) multipartRoots.add(GunCollision.root(part));
            AABB search = new AABB(center, center).inflate(radius + 2.0D);
            for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, search)) {
                Entity root = GunCollision.root(candidate);
                LivingEntity living = root instanceof LivingEntity r ? r : candidate;
                // A multipart root's coarse box is not an additional damageable surface.
                if (!multipartRoots.contains(living)) considerBlastVictim(level, owner, center, damage, radius, living, candidate, byRoot);
            }
            for (PartEntity<?> part : level.getPartEntities()) {
                Entity root = GunCollision.root(part);
                if (root instanceof LivingEntity living) {
                    considerBlastVictim(level, owner, center, damage, radius, living, part, byRoot);
                }
            }
        }
        LivingEntity directRoot = directVictim == null ? null : rootLiving(directVictim);
        if (directRoot != null && directDamage > 0 && canHit(owner, directVictim)) {
            BlastVictim splash = byRoot.get(directRoot);
            if (splash == null || directDamage >= splash.amount) {
                // Only a winning direct share replaces the actual part selected by visible splash.
                byRoot.put(directRoot, new BlastVictim(directRoot, directVictim, directDamage));
            }
        }
        List<BlastVictim> candidates = new ArrayList<>(byRoot.values());
        candidates.sort(Comparator.comparing(victim -> victim.root.getUUID()));
        Holder<DamageType> holder = holder(level, EXPLOSIVE);
        if (holder == null) return false;
        boolean directAccepted = false;
        for (BlastVictim victim : candidates) {
            boolean isDirect = victim.root == directRoot;
            if (isDirect ? !canHit(owner, victim.entity) : !isExplosionVictim(level, owner, victim.root)) continue;
            DamageSource source = new RifleDamageSource(holder, direct, owner, null, false);
            boolean accepted = hurt(victim.entity, source, victim.amount, 0);
            if (isDirect) directAccepted = accepted;
        }
        return directAccepted;
    }

    /**
     * Evaluate each surface's visibility and falloff before taking the strongest effective share for its living root.
     */
    private static void considerBlastVictim(ServerLevel level, @Nullable Entity owner, Vec3 center, float damage, double radius,
          LivingEntity living, Entity struck, Map<LivingEntity, BlastVictim> byRoot) {
        if (!isExplosionVictim(level, owner, living)) {
            return;
        }
        Vec3 struckCenter = struck.getBoundingBox().getCenter();
        double distanceSquared = struckCenter.distanceToSqr(center);
        if (distanceSquared > radius * radius || !hasLineOfSight(level, center, struckCenter)) {
            return;
        }
        float amount = damage * (float) Math.max(0, 1 - Math.sqrt(distanceSquared) / radius);
        if (!(amount > 0)) return;
        BlastVictim existing = byRoot.get(living);
        if (existing == null || amount > existing.amount) byRoot.put(living, new BlastVictim(living, struck, amount));
    }

    /**
     * One deduplicated blast victim and the actual entity that is struck for it.
     */
    private static final class BlastVictim {

        private final LivingEntity root;
        private final Entity entity;
        private final float amount;

        private BlastVictim(LivingEntity root, Entity entity, float amount) {
            this.root = root;
            this.entity = entity;
            this.amount = amount;
        }
    }

    /**
     * {@return whether a living entity is a legal victim of a rifle blast}.
     */
    private static boolean isExplosionVictim(ServerLevel level, @Nullable Entity owner, LivingEntity candidate) {
        if (!candidate.isAlive() || candidate.isRemoved() || candidate.isDeadOrDying()) {
            return false;
        }
        Entity root = GunCollision.root(candidate);
        if (owner != null && (root == owner || candidate == owner)) {
            return false;
        }
        if (candidate instanceof Player other) {
            if (other.isSpectator() || other.isCreative() || other.getAbilities().invulnerable) {
                return false;
            }
            if (owner instanceof Player shooter) {
                MinecraftServer server = level.getServer();
                if (server != null && !server.isPvpAllowed()) {
                    return false;
                }
                if (sharesTeam(shooter, other)) {
                    return false;
                }
                return shooter.canHarmPlayer(other) && other.canHarmPlayer(shooter);
            }
            return true;
        }
        if (owner instanceof Player shooter) {
            return !ownedByShooterOrAlly(level, shooter, candidate) && !sharesTeam(shooter, candidate);
        }
        return true;
    }

    /**
     * {@return whether the victim is owned by the shooter or by a player on the shooter's team}.
     */
    private static boolean ownedByShooterOrAlly(ServerLevel level, Player shooter, LivingEntity candidate) {
        if (!(candidate instanceof OwnableEntity ownable)) {
            return false;
        }
        UUID ownerId = ownable.getOwnerUUID();
        if (ownerId == null) {
            return false;
        }
        if (ownerId.equals(shooter.getUUID())) {
            return true;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return false;
        }
        Player ownerPlayer = server.getPlayerList().getPlayer(ownerId);
        return ownerPlayer != null && sharesTeam(shooter, ownerPlayer);
    }

    /**
     * {@return whether both entities are on the same or an allied scoreboard team}.
     */
    private static boolean sharesTeam(Player attacker, Entity other) {
        Team ownTeam = attacker.getTeam();
        if (ownTeam == null) {
            return false;
        }
        Team otherTeam = other.getTeam();
        return otherTeam != null && (ownTeam.isAlliedTo(otherTeam) || otherTeam.isAlliedTo(ownTeam));
    }

    /**
     * {@return whether the loaded world is clear between two points}.
     *
     * <p>The segment is traced through {@link GunCollision#traceBlocks(Level, Vec3, Vec3)}, so it is truncated at the first
     * unloaded chunk boundary. A truncated trace never counts as clear, and neither does a block hit that is not exactly at
     * the target: a victim behind a wall or across unloaded terrain is not hit.
     */
    public static boolean hasLineOfSight(Level level, Vec3 from, Vec3 to) {
        HitResult hit = GunCollision.traceBlocks(level, from, to);
        return hit.getType() == HitResult.Type.MISS && hit.getLocation().distanceToSqr(to) < 1.0E-4D;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Laser beam
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Fires the native Mekanism laser from the server eye of a shooter along its server look direction.
     *
     * <p>The beam is evaluated one segment at a time, in the order of the intersections: the nearest block or entity hit of
     * the current segment ends it, the entity is processed, and the beam continues from the resolved crossing position with
     * the refracted share. Every segment is bounded by the nearest wall (or by the loaded-world truncation), so a refracted
     * beam can never reach an entity behind a solid wall. Per entity the native Mekanism laser rules apply:
     * <ol>
     * <li>an entity that is invulnerable to the laser absorbs the whole beam and ends it;</li>
     * <li>the native {@code LivingEntity#hurt} pipeline is used <b>once</b> with the registry-backed
     * {@link MekanismDamageTypes#LASER} source, so the shield block event, shield durability and statistics, armor,
     * enchantments, effects, hurt interval, totems and death messages all run exactly once and natively. The native laser
     * damage type keeps all its tags; this code never creates a dynamic damage type;</li>
     * <li>inside that one native call, {@code GunLaserArmorMixin} hands the native armor stage a reduced input: the
     * {@link ILaserDissipation} shares of the worn armor are evaluated on the damage that survived the native shield block,
     * dissipation removes a share, refraction removes a further share, and only the remaining energy reaches the native
     * {@code CombatRules}/{@code hurtArmor} step - so armor and toughness reduce the smaller value, in the native order;</li>
     * <li>the blocked and refracted amounts are read back from that one hit, so the beam continuation is based on what
     * the native pipeline really did, not on a separately posted shield event.</li>
     * </ol>
     * Nothing is dug, nothing is ignited, no receptor is powered and no fire effect is invented: a wall ends the beam.
     *
     * @param shooter shooter of the beam
     * @param damage  laser damage at the origin
     * @param range   maximum beam length in blocks
     *
     * @return the authoritative end point of the beam, already clipped to the first wall
     */
    public static Vec3 fireLaser(ServerPlayer shooter, float damage, double range) {
        WeaponMuzzle.Launch launch = WeaponMuzzle.resolve(shooter, WeaponMuzzle.Kind.RIFLE, range);
        return fireLaser(shooter, launch.origin(), launch.direction(), damage, range);
    }

    /**
     * Fires the native Mekanism laser from an explicit origin and direction.
     *
     * @param shooter   shooter of the beam
     * @param origin    origin of the beam
     * @param direction aim direction, normalised here
     * @param damage    laser damage at the origin
     * @param range     maximum beam length in blocks
     *
     * @return the authoritative end point of the beam
     */
    public static Vec3 fireLaser(ServerPlayer shooter, Vec3 origin, Vec3 direction, float damage, double range) {
        return fireLaser(shooter, origin, direction, damage, range, null);
    }

    public record BeamImpact(HitResult hit, boolean accepted) {}

    public static Vec3 fireLaser(ServerPlayer shooter, Vec3 origin, Vec3 direction, float damage, double range,
          @Nullable Consumer<BeamImpact> impact) {
        double maxDistance = Math.max(0.0D, range);
        Vec3 dir = direction.lengthSqr() < 1.0E-9D ? shooter.getViewVector(1.0F) : direction.normalize();
        Vec3 end = origin.add(dir.scale(maxDistance));
        Level level = shooter.level();
        if (!(level instanceof ServerLevel serverLevel)) {
            return end;
        }
        if (!(damage > 0.0F) || maxDistance <= 0.0D) {
            return firstWall(serverLevel, origin, end);
        }
        List<Entity> struck = new ArrayList<>();
        Vec3 cursor = origin;
        float remaining = damage;
        for (int guard = 0; guard < 64 && remaining > 0.0F; guard++) {
            HitResult hit = traceIgnoring(serverLevel, cursor, end, shooter, struck);
            Vec3 point = hit.getLocation();
            if (hit instanceof EntityHitResult entityHit) {
                Entity target = entityHit.getEntity();
                struck.add(target);
                float[] result = processLaserEntity(serverLevel, shooter, origin, target, remaining);
                remaining = result[0];
                if (result[1] > 0.5F) {
                    if (impact != null) impact.accept(new BeamImpact(hit, result[2] > .5F));
                    return point;
                }
                //Continue just past the crossed surface. The whole root of this entity is already in the struck list, so the
                //small advance cannot re-hit it; it only keeps an overlapping foreign box from resolving at the same point.
                if (point.distanceToSqr(end) <= 1.0E-6D) {
                    //The target stands exactly at the end of the range: there is no segment left for a refracted beam
                    if (impact != null) impact.accept(new BeamImpact(hit, result[2] > .5F));
                    return point;
                }
                cursor = point.add(dir.scale(1.0E-3D));
                continue;
            }
            //A block hit as well as a miss both report their authoritative, already clipped or truncated location. The miss
            //location must be respected: replacing it with the original full-range end would draw the beam through unloaded
            //terrain or through the remaining range after a wall.
            if (impact != null && hit.getType() != HitResult.Type.MISS) impact.accept(new BeamImpact(hit, true));
            return point;
        }
        return cursor;
    }

    /**
     * {@return the authoritative first wall or truncated end of a segment, without any entity involved}.
     */
    private static Vec3 firstWall(ServerLevel level, Vec3 from, Vec3 to) {
        return GunCollision.traceBlocks(level, from, to).getLocation();
    }

    /**
     * {@return the nearest block or entity hit of a beam segment, skipping entities this beam already processed}.
     *
     * <p>The entity filter is applied inside {@link GunCollision#trace(Level, Vec3, Vec3, Entity, double, java.util.function.
     * Predicate)}, so the search is still bounded by the nearest wall and by loaded terrain. A previously processed entity
     * can therefore never make the beam look past a wall.
     */
    private static HitResult traceIgnoring(ServerLevel level, Vec3 from, Vec3 to, ServerPlayer shooter, List<Entity> struck) {
        return GunCollision.trace(level, from, to, shooter, GunCollision.DEFAULT_INFLATION,
              candidate -> !isStruck(candidate, struck));
    }

    private static boolean isStruck(Entity candidate, List<Entity> struck) {
        Entity root = GunCollision.root(candidate);
        for (Entity entity : struck) {
            if (entity == candidate || GunCollision.root(entity) == root) {
                return true;
            }
        }
        return false;
    }

    /**
     * Applies the native laser rules for one entity of the beam with exactly one native hurt call.
     *
     * <p>The actual hit entity is forwarded (a part stays a part), while armor, protection and the laser attenuation are
     * evaluated on its living root. The native hurt call runs the shield, armor, enchantment, effect, totem and death
     * pipeline once; the {@link LaserHit} of this hit registers itself while that call runs and
     * {@code GunLaserArmorMixin} asks it for the reduced armor input inside the native
     * {@code getDamageAfterArmorAbsorb} call, which is where the refracted share is also recorded.
     *
     * @return {@code [remaining damage after the entity, 1 when the beam ends here and 0 when it continues]}
     */
    private static float[] processLaserEntity(ServerLevel level, ServerPlayer shooter, Vec3 beamOrigin, Entity target,
          float damage) {
        LivingEntity living = target instanceof LivingEntity direct ? direct
              : GunCollision.root(target) instanceof LivingEntity root ? root : null;
        DamageSource source = laserSource(level, beamOrigin, shooter);
        if (source == null || living == null) {
            return new float[]{damage, 1.0F, 0.0F};
        }
        if (living.isInvulnerableTo(source)) {
            //An entity immune to the laser absorbs the whole beam
            return new float[]{0.0F, 1.0F, 0.0F};
        }
        if (!canHit(shooter, living)) {
            //A protected target is opaque: the beam never passes through another player the shooter may not harm
            return new float[]{damage, 1.0F, 0.0F};
        }
        LaserHit hit = new LaserHit(target, living, source, damage);
        boolean accepted;
        try {
            accepted = target.hurt(source, damage);
        } finally {
            hit.close();
        }
        if (!accepted) {
            //A full shield block, a cancelled hit or an invulnerable target ends the beam here; a partial block returns true
            //and its refracted share is already recorded from the same hit
            return new float[]{0.0F, 1.0F, 0.0F};
        }
        if (hit.wasBlockedCompletely()) {
            //The native shield consumed the whole hit even though hurt reported an accepted sequence
            return new float[]{0.0F, 1.0F, 0.0F};
        }
        return hit.refracted > 0.0F ? new float[]{hit.refracted, 0.0F, 1.0F} : new float[]{0.0F, 1.0F, 1.0F};
    }

    /**
     * One running laser hit, its exact damage container and the attenuation it applies to the native armor input.
     *
     * <p>Instances are kept in a small per-thread stack, because the native damage pipeline is re-entrant. Only the exact
     * living root and source of a running entry are attenuated, and the stack is searched from the innermost entry. The
     * container is bound on the incoming damage event of that very hit; the attenuation itself is consumed by
     * {@code GunLaserArmorMixin} at the native {@code getDamageAfterArmorAbsorb} call, before the native armor and toughness
     * reduction and before the native armor wear.
     */
    private static final class LaserHit {

        private static final ThreadLocal<ArrayList<LaserHit>> ACTIVE = ThreadLocal.withInitial(ArrayList::new);

        private final Entity target;
        private final LivingEntity living;
        private final DamageSource source;
        /**
         * Damage that entered the native hit; used to recognise a shield that consumed the whole hit.
         */
        private final float incoming;
        private DamageContainer container;
        private boolean consumed;
        private float refracted;
        private float blocked;
        private boolean closed;

        private LaserHit(Entity target, LivingEntity living, DamageSource source, float incoming) {
            this.target = target;
            this.living = living;
            this.source = source;
            this.incoming = incoming;
            ACTIVE.get().add(this);
        }

        /**
         * Binds the container of exactly this hit.
         *
         * <p>No reduction callback is registered any more: the attenuation is not a share of the native armor result, it is a
         * smaller input for the native armor stage.
         */
        private void attach(DamageContainer container) {
            if (closed || this.container != null) {
                return;
            }
            this.container = container;
            this.blocked = Math.max(0.0F, container.getBlockedDamage());
        }

        /**
         * Applies dissipation and refraction to the damage that survived the native shield block and returns the energy that
         * the native armor step may reduce and wear the armor with.
         *
         * <p>The worn armor is scanned exactly like the native laser does: the dissipation shares remove energy, the
         * refraction share is removed from the target and handed back to the beam. The result is therefore the input of the
         * vanilla {@code CombatRules#getDamageAfterAbsorb} call and of {@code hurtArmor}, so armor and toughness reduce the
         * already reduced value and the armor is worn by it - the native order, only smaller.
         *
         * <p>The refracted share is recorded exactly once per hit: a second call for the same hit (a re-entered native armor
         * stage) returns the input unchanged instead of refracting twice.
         */
        private float armorInput(float damage) {
            if (closed || consumed) {
                return damage;
            }
            consumed = true;
            if (!(damage > 0.0F)) {
                return damage;
            }
            double dissipationPercent = 0.0D;
            double refractionPercent = 0.0D;
            for (ItemStack armor : living.getArmorSlots()) {
                if (armor.isEmpty()) {
                    continue;
                }
                ILaserDissipation dissipation = armor.getCapability(Capabilities.LASER_DISSIPATION);
                if (dissipation == null) {
                    continue;
                }
                dissipationPercent += dissipation.getDissipationPercent();
                refractionPercent += dissipation.getRefractionPercent();
                if (dissipationPercent >= 1.0D) {
                    break;
                }
            }
            double dissipation = Math.max(0.0D, Math.min(1.0D, dissipationPercent));
            double refraction = Math.max(0.0D, Math.min(1.0D, refractionPercent));
            float afterDissipation = (float) (damage * (1.0D - dissipation));
            this.refracted = Math.max(0.0F, (float) (afterDissipation * refraction));
            return Math.max(0.0F, afterDissipation - this.refracted);
        }

        /**
         * {@return whether the native shield consumed the whole hit}, so the beam ends at this entity.
         *
         * <p>The blocked amount is the one the native shield stage recorded on this hit's container; when the hit never
         * reached a container, the hit itself was rejected and the caller already ends the beam.
         */
        private boolean wasBlockedCompletely() {
            float shielded = container != null ? Math.max(0.0F, container.getBlockedDamage()) : this.blocked;
            return shielded > 0.0F && shielded >= incoming;
        }

        private void close() {
            if (closed) {
                return;
            }
            closed = true;
            ArrayList<LaserHit> stack = ACTIVE.get();
            stack.remove(this);
            if (stack.isEmpty()) {
                ACTIVE.remove();
            }
        }

        /**
         * {@return the running laser hit of this exact entity and source that still owns an unattended container, or
         *         {@code null}}.
         *
         * <p>The lookup is scoped by the exact source identity and the exact entity, so a laser of another shooter, another
         * beam, another target or an already finished hit is never attenuated, and a hit that was never bound to its container
         * by the incoming damage event (a cancelled hit) can never consume the attenuation of another hit.
         */
        @Nullable
        private static LaserHit current(LivingEntity entity, DamageSource source) {
            ArrayList<LaserHit> stack = ACTIVE.get();
            for (int i = stack.size() - 1; i >= 0; i--) {
                LaserHit hit = stack.get(i);
                if (hit.source == source && (hit.living == entity || hit.target == entity)) {
                    return hit;
                }
            }
            return null;
        }
    }

    /**
     * {@return the native armor input of a laser hit after its dissipation and refraction, or the unchanged value}.
     *
     * <p>Called exactly once per native {@code LivingEntity#getDamageAfterArmorAbsorb} call by
     * {@code dev.likeazusa2.mekanismarmory.mixin.GunLaserArmorMixin}, with the value the native method is about to hand to
     * {@code CombatRules#getDamageAfterAbsorb} and to {@code hurtArmor}.
     *
     * <p>The reduction applies only when this entity and this exact source really belong to a rifle laser hit that is running
     * right now, so every other damage source, every other target and every native laser block keeps its native armor input
     * bit for bit. Nothing else is touched: no attribute, no hurt interval, no timer, no shield state and no armor value. The
     * value is never increased.
     *
     * @param entity native target of the armor stage, may be {@code null}
     * @param source native damage source of the armor stage, may be {@code null}
     * @param damageValue native armor input the vanilla method would use
     *
     * @return the reduced armor input of a running rifle laser hit, otherwise {@code damageValue} unchanged
     */
    public static float laserArmorInput(@Nullable LivingEntity entity, @Nullable DamageSource source, float damageValue) {
        if (entity == null || source == null || !(damageValue > 0.0F) || entity.level().isClientSide()) {
            return damageValue;
        }
        LaserHit hit = LaserHit.current(entity, source);
        if (hit == null) {
            return damageValue;
        }
        return Math.min(damageValue, hit.armorInput(damageValue));
    }

    /**
     * {@return the native, registry backed laser damage source attributed to the shooter at the beam origin, or
     *         {@code null}}.
     *
     * <p>The holder comes from the damage type registry, so every native laser tag ({@code bypasses_cooldown},
     * {@code no_knockback}, {@code panic_causes}, {@code always_hurts_ender_dragons}, ...) is preserved. No dynamic
     * {@code Holder.direct} type is ever created. The direct entity stays empty, exactly like a native laser block; the
     * shooter is the causing entity and the beam origin is the source position, which is what makes the native shield facing
     * check work.
     */
    @Nullable
    private static DamageSource laserSource(ServerLevel level, Vec3 origin, ServerPlayer shooter) {
        Holder<DamageType> holder = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
              .getHolder(MekanismDamageTypes.LASER.key()).orElse(null);
        if (holder == null) {
            LOGGER.warn("The native Mekanism laser damage type is unavailable");
            return null;
        }
        return new DamageSource(holder, null, shooter, origin);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Radiation beam
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Fires the radiation beam: the first collision of the beam is radiated once by the native radiation manager, then receives
     * the optional laser-amplifier direct damage on the same collision.
     *
     * <p>No environmental radiation source is created, so the native radiation switch, the native player mode gate, the native
     * per-entity radiation resistance and the radiation shielding of the armor decide whether and how much dose is really
     * accumulated. A positive laser-amplifier bonus uses the native laser damage path in addition to the dose. A target that fully
     * rejects the dose still is the impact of the shot, which is why the impact point is returned for every collision - a
     * paid shot is never reported as a miss because radiation was disabled or fully shielded.
     *
     * @param shooter           shooter of the beam
     * @param doseMillisieverts configured dose in mSv; zero is inert
     * @param range             beam length in blocks
     *
     * @return the authoritative impact point of the beam, clipped to the first wall
     */
    public static Vec3 fireRadiation(ServerPlayer shooter, int doseMillisieverts, double range) {
        WeaponMuzzle.Launch launch = WeaponMuzzle.resolve(shooter, WeaponMuzzle.Kind.RIFLE, range);
        return fireRadiation(shooter, launch.origin(), launch.direction(), doseMillisieverts, range);
    }

    /**
     * Fires the radiation beam from an explicit origin and direction.
     *
     * @param shooter           shooter of the beam
     * @param origin            origin of the beam
     * @param direction         aim direction, normalised here
     * @param doseMillisieverts dose in mSv
     * @param range             beam length in blocks
     *
     * @return the authoritative impact point of the beam
     */
    public static Vec3 fireRadiation(ServerPlayer shooter, Vec3 origin, Vec3 direction, int doseMillisieverts, double range) {
        return fireRadiation(shooter, origin, direction, doseMillisieverts, range, null);
    }

    public static Vec3 fireRadiation(ServerPlayer shooter, Vec3 origin, Vec3 direction, int doseMillisieverts, double range,
          @Nullable Consumer<BeamImpact> listener) {
        return fireRadiation(shooter, origin, direction, doseMillisieverts, 0.0F, range, listener);
    }

    /** Resolves one radiation beam tick with direct laser damage and an optional dose on the same first collision. */
    public static Vec3 fireRadiation(ServerPlayer shooter, Vec3 origin, Vec3 direction, int doseMillisieverts,
          float amplifiedDamage, double range, @Nullable Consumer<BeamImpact> listener) {
        double maxDistance = Math.max(0.0D, range);
        Vec3 dir = direction.lengthSqr() < 1.0E-9D ? shooter.getViewVector(1.0F) : direction.normalize();
        Vec3 end = origin.add(dir.scale(maxDistance));
        Level level = shooter.level();
        if (!(level instanceof ServerLevel serverLevel)) {
            return end;
        }
        HitResult hit = GunCollision.trace(serverLevel, origin, end, shooter, GunCollision.DEFAULT_INFLATION);
        //Both a block hit and a miss carry the authoritative end of the loaded sweep: a miss at the first unloaded chunk
        //boundary must be respected and never replaced by the original full-range end.
        Vec3 impact = hit.getLocation();
        if ((doseMillisieverts <= 0 && !(amplifiedDamage > 0.0F)) || !(hit instanceof EntityHitResult entityHit)) {
            if (listener != null && hit.getType() != HitResult.Type.MISS) listener.accept(new BeamImpact(hit, doseMillisieverts > 0));
            return impact;
        }
        Entity target = entityHit.getEntity();
        LivingEntity living = target instanceof LivingEntity direct ? direct
              : GunCollision.root(target) instanceof LivingEntity root ? root : null;
        if (living == null || !canHit(shooter, living)) {
            if (listener != null) listener.accept(new BeamImpact(hit, false));
            return impact;
        }
        if (doseMillisieverts > 0) {
            //Exactly one native dose per shot. The manager applies the radiation switch, the player mode gate and the radiation
            //resistance of the target itself.
            IRadiationManager.INSTANCE.radiate(living, doseMillisieverts / 1000.0D);
        }
        if (amplifiedDamage > 0.0F && Float.isFinite(amplifiedDamage)) {
            //Keep amplified damage on the same first collision as its dose, using the native laser armor/shield/death path.
            processLaserEntity(serverLevel, shooter, origin, target, amplifiedDamage);
        }
        if (listener != null) listener.accept(new BeamImpact(hit, true));
        return impact;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Attribution helpers
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * {@return whether the source is one of the rifle projectile damage types}.
     *
     * @param source source to test, may be {@code null}
     */
    public static boolean isGunSource(@Nullable DamageSource source) {
        return source != null && (source.is(KINETIC) || source.is(EXPLOSIVE) || source.is(ACID) || source.is(ACID_BURN));
    }

    /**
     * {@return the owner of a projectile as a player, or {@code null}}.
     *
     * @param projectile projectile entity
     */
    @Nullable
    public static Player shooterOf(Projectile projectile) {
        return projectile.getOwner() instanceof Player player ? player : null;
    }

    /**
     * {@return the living root of an arbitrary hit entity, or {@code null}}.
     *
     * @param entity hit entity
     */
    @Nullable
    public static LivingEntity livingRoot(Entity entity) {
        return rootLiving(entity);
    }

    /**
     * {@return the dragon that owns a dragon part, or {@code null} for another entity}.
     *
     * @param entity hit entity
     */
    @Nullable
    public static EnderDragon dragonOf(Entity entity) {
        if (entity instanceof EnderDragonPart part) {
            //The part type is PartEntity<EnderDragon>, so the parent is already statically typed
            return part.getParent();
        }
        return entity instanceof EnderDragon dragon ? dragon : null;
    }

    /**
     * {@return the splash damage of a direct explosive damage value}.
     *
     * @param direct configured direct damage of the tier
     */
    public static float splashDamage(float direct) {
        return direct * EXPLOSIVE_SPLASH_MULTIPLIER;
    }

    /**
     * {@return the identifier of the laser damage type}, for logs and reports.
     */
    public static ResourceLocation laserDamageTypeId() {
        return MekanismDamageTypes.LASER.key().location();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Event subscribers
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Event subscribers of the rifle damage and of the transient corrosion lifecycle.
     *
     * <p>They are separate from the static helpers above so a test can call the helpers directly and still exercise the exact
     * production path through the bus. All of them are server only and all of them are idempotent. The corrosion lifecycle is
     * driven entirely from here: the same production tick advances every loaded corrosion, and the native join, leave, death,
     * unload and server stop events cleanse the transient armor modifier. No separate lifecycle subscriber exists in
     * {@link GunCorrosion}.
     */
    @EventBusSubscriber(modid = MekanismArmory.MOD_ID)
    public static final class Events {

        private Events() {
        }

        /**
         * Registers the exact-hit modifiers of a running projectile or laser hit on exactly that hit.
         */
        @SubscribeEvent
        public static void onIncomingDamage(LivingIncomingDamageEvent event) {
            GunDamage.onIncomingDamage(event);
        }

        /**
         * Clears the corrosion of a dying entity.
         */
        @SubscribeEvent
        public static void onDeath(LivingDeathEvent event) {
            unlessClientSide(event.getEntity(), () -> GunCorrosion.clear(event.getEntity()));
        }

        /**
         * Clears any transient corrosion when a living entity joins a level.
         *
         * <p>This covers a fresh player session, a reload that restores a saved entity and a chunk that loads an entity which
         * still carried a stale modifier from an older build. Corrosion is never saved, so joining always starts clean.
         */
        @SubscribeEvent
        public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
            if (!event.getLevel().isClientSide() && event.getEntity() instanceof LivingEntity living) {
                GunCorrosion.clear(living);
            }
        }

        /**
         * Clears the corrosion as soon as an entity really leaves a level (logout, dimension change, removal).
         */
        @SubscribeEvent
        public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
            if (!event.getLevel().isClientSide() && event.getEntity() instanceof LivingEntity living) {
                GunCorrosion.clear(living);
            }
        }

        /**
         * Clears the corrosion of a level that unloads, as an additional safety net for entities that are removed with it.
         */
        @SubscribeEvent
        public static void onLevelUnload(LevelEvent.Unload event) {
            GunCorrosion.clearLevel(event.getLevel());
        }

        /**
         * Advances the running corrosion of every living entity on its own server tick.
         *
         * <p>This is the regular production expiry path: the corrosion lifetime is server time based, so a target that was not
         * ticked for a while is cleansed the next time it ticks, and the armor modifier is re-asserted while the corrosion
         * runs. An entity that died or was removed in the meantime is cleansed here as well.
         */
        @SubscribeEvent
        public static void onLivingTick(EntityTickEvent.Post event) {
            if (event.getEntity() instanceof LivingEntity living && !living.level().isClientSide()) {
                GunCorrosion.tick(living);
            }
        }

        /**
         * Drops every corrosion when the server stops; the modifiers are transient and must not survive a session.
         */
        @SubscribeEvent
        public static void onServerStopping(ServerStoppingEvent event) {
            GunCorrosion.clearAll();
        }

        @SubscribeEvent
        public static void onTracking(net.neoforged.neoforge.event.entity.player.PlayerEvent.StartTracking event) {
            if (event.getTarget() instanceof LivingEntity living && !living.level().isClientSide()) GunCorrosion.sync(living);
        }

        private static void unlessClientSide(LivingEntity entity, Runnable action) {
            if (!entity.level().isClientSide()) {
                action.run();
            }
        }
    }
}
