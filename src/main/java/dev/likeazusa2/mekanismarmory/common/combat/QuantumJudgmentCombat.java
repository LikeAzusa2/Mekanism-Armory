package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.QuantumJudgmentUnit;
import dev.likeazusa2.mekanismarmory.common.network.QuantumCutPayload;
import dev.likeazusa2.mekanismarmory.common.network.QuantumVisuals;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import dev.likeazusa2.mekanismarmory.mixin.QuantumExecutionSpawnAccessor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.api.gear.IModule;
import mekanism.api.gear.IModuleContainer;
import mekanism.api.gear.config.ModuleConfig;
import mekanism.common.util.StorageUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Whole release pipeline of the Quantum Judgment verdict.
 *
 * <h2>Charge session</h2>
 * A charge session is opened by {@code ActiveAbilityRouter#use(Level, Player, InteractionHand)} and is <b>pinned</b>: the exact
 * sword stack object, the exact {@link ServerPlayer} instance, the exact level and the native enabled config object of the
 * quantum unit are stored. Every tick of that player re-validates the pin, so a removed or disabled unit, a stack that left
 * the main hand, a dimension change, a death and a logout all end the charge - including a disable and re-enable, because a
 * native config change replaces the pinned config object even when the current value returns to the old one. Filter configs
 * may be edited while charging and are re-read at release. The native item use is ended by {@code stopUsingItem} in the same
 * step, so the client never keeps the charge pose of an invalid session.
 *
 * <h2>Targeting</h2>
 * A release is a cone of {@value QuantumJudgmentUnit#RANGE} blocks with a half angle of
 * {@value QuantumJudgmentUnit#CONE_HALF_ANGLE_DEGREES} degrees. Candidates are the living entities of the level and the real
 * {@link PartEntity parts} of multi-part entities, whose own boxes are queried even when the box of their parent lies outside
 * the search volume; a part that is really hit and really visible contributes its parent, and only then is the parent
 * deduplicated - the parent box itself is never an attack surface of its own. A candidate counts only when the line of sight
 * ({@link ClipContext.Block#COLLIDER}, no fluids) from the eye to the nearest contact point of its real box is free, so a
 * wall neither lets the verdict reach around a corner nor gets destroyed. Sorting is by the distance of that contact and then
 * by entity id, and at most {@value QuantumJudgmentUnit#MAX_TARGETS} targets are kept.
 *
 * <h2>Payment</h2>
 * The whole price is prepaid before the first target is touched. At least one natively confirmed death keeps the prepayment
 * once, applies the native item cooldown and shows one short effect, settled in a {@code finally} block so an unconfirmed
 * {@code Error} cannot skip it; an empty or completely refused release adds exactly the extracted amount back to the live
 * balance of the same paid container handle, without a cooldown and without an effect.
 *
 * <h2>Visual projection</h2>
 * The release pipeline is also the server half of the slash and cut visuals: a started verdict charge announces its start,
 * every ended charge announces its cancel - including a death or logout, a removed or disabled unit, a level change, an early
 * release and every failed release - and a release with at least one natively confirmed death commits exactly once.
 * Cut geometry is captured from each planned target <em>before</em> its native death and is only sent for a confirmed death.
 * All of these calls go through {@code QuantumVisuals} and are isolated, so a failing visual can neither change the outcome,
 * the fee, the cooldown nor hide the original exception of the release.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class QuantumJudgmentCombat {

    private static final Logger LOGGER = LoggerFactory.getLogger("MekanismArmory/QuantumJudgment");

    /**
     * Live charge session per player instance. {@link IdentityHashMap} does not use {@code Entity.equals}/{@code hashCode}
     * (which are the entity id), so a respawned player that received the old entity id again can never inherit a charge.
     */
    private static final Map<ServerPlayer, Session> SESSIONS = new IdentityHashMap<>();

    private QuantumJudgmentCombat() {
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Category
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Target category of the verdict. A player is neutral in this classification, which is why the neutral filter alone can
     * make the verdict reach players.
     */
    public enum TargetCategory {
        /**
         * Enemy creatures and monsters.
         */
        HOSTILE,
        /**
         * Players and neutral creatures.
         */
        NEUTRAL,
        /**
         * Everything else that is alive.
         */
        FRIENDLY
    }

    /**
     * Classifies one living entity.
     *
     * <p>A {@link Player} or a {@link NeutralMob} is neutral first; everything else that is an {@code Enemy} of the native
     * combat API or of the {@code MONSTER} spawn category is hostile; everything else is friendly.
     *
     * @param entity entity to classify
     *
     * @return the category of this entity
     */
    public static TargetCategory classify(LivingEntity entity) {
        if (entity instanceof Player || entity instanceof NeutralMob) {
            return TargetCategory.NEUTRAL;
        }
        if (entity instanceof net.minecraft.world.entity.monster.Enemy
              || entity.getType().getCategory() == MobCategory.MONSTER) {
            return TargetCategory.HOSTILE;
        }
        return TargetCategory.FRIENDLY;
    }

    /**
     * {@return whether the configured filters of this weapon unit include this category}.
     *
     * @param custom   configured unit instance of the exact stack
     * @param category category of one target
     */
    public static boolean allows(QuantumJudgmentUnit custom, TargetCategory category) {
        return switch (category) {
            case HOSTILE -> custom.targetsHostile();
            case NEUTRAL -> custom.targetsNeutral();
            case FRIENDLY -> custom.targetsFriendly();
        };
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Charge session
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Opens a charge session for this player and this exact stack.
     *
     * <p>The caller has already validated the enabled unit. Besides the sword, the player and the level, this method pins the
     * identity of the native enabled config of the quantum unit. A native config change replaces that config object, so a
     * disabled and re-enabled unit is still recognised as an invalid session even though the current value equals the pinned
     * one. Filter configs are deliberately not pinned: they may be edited while the charge is held and are re-read at release.
     *
     * <p>It never pays anything: a session that is invalidated or released early costs nothing.
     *
     * @param player using player
     * @param stack  exact main hand stack
     *
     * @return whether the session was opened
     */
    static boolean startCharge(ServerPlayer player, ItemStack stack) {
        if (player == null || stack == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        IModule<QuantumJudgmentUnit> quantum = quantumModule(stack);
        if (quantum == null) {
            return false;
        }
        ModuleConfig<Boolean> enabledConfig = quantum.getConfig(ModuleConfig.ENABLED_KEY);
        if (enabledConfig == null || !Boolean.TRUE.equals(enabledConfig.get())) {
            return false;
        }
        Session replaced = SESSIONS.put(player, new Session(player, level, stack, enabledConfig));
        if (replaced != null) {
            //A replaced charge ends the visual state of the old session before the new verdict may start its own
            endVisuals(player, replaced);
        }
        //Only a really opened verdict charge starts the release animation
        visualStart(player);
        return true;
    }

    /**
     * {@return whether a charge session is currently pinned for this exact player instance}.
     *
     * @param player player to query
     */
    static boolean hasPinnedSession(ServerPlayer player) {
        return player != null && SESSIONS.containsKey(player);
    }

    /**
     * Re-validates every pinned session once per player tick and ends the ones that became invalid.
     *
     * @param event native player tick event
     */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.level().isClientSide()) {
            return;
        }
        Session session = SESSIONS.get(player);
        if (session == null) {
            return;
        }
        if (!session.stillValid(player)) {
            SESSIONS.remove(player);
            //The visual action of an invalidated session ends before the native use is stopped
            endVisuals(player, session);
            stopUse(player, session);
            return;
        }
        session.tick();
    }

    /**
     * Drops the session of a player that left the server.
     *
     * @param event native player event
     */
    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            endVisuals(player, SESSIONS.remove(player));
        }
    }

    /**
     * Drops the session of a player that changed dimension: the pinned level is gone.
     *
     * @param event native player event
     */
    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            endVisuals(player, SESSIONS.remove(player));
        }
    }

    /**
     * Drops every session of a level that unloads.
     *
     * @param event native level event
     */
    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            Iterator<Map.Entry<ServerPlayer, Session>> entries = SESSIONS.entrySet().iterator();
            while (entries.hasNext()) {
                Map.Entry<ServerPlayer, Session> entry = entries.next();
                if (entry.getValue().level == level) {
                    entries.remove();
                    endVisuals(entry.getKey(), entry.getValue());
                }
            }
        }
    }

    /**
     * Drops every session when the server stops.
     *
     * @param event native server event
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (Map.Entry<ServerPlayer, Session> entry : SESSIONS.entrySet()) {
            endVisuals(entry.getKey(), entry.getValue());
        }
        SESSIONS.clear();
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Targeting
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Builds the complete, deterministically ordered plan of this release.
     *
     * @param level    server level of the attacker
     * @param attacker attacking player
     *
     * @return the targets of this release, nearest real contact first
     */
    public static List<LivingEntity> selectTargets(ServerLevel level, ServerPlayer attacker) {
        return new ArrayList<>(plan(level, attacker));
    }

    /**
     * {@return whether this target may be struck by the verdict of this attacker}.
     *
     * <p>The gate combines the category filter of the exact weapon unit with the shared legality rules: the attacker itself,
     * dying or removed entities, allied and same-team entities, the attacker's own and allied pets (including owners that are
     * offline or in another dimension), creative, spectator, spawn protected and invulnerable players, the server PvP switch,
     * the native {@code canHarmPlayer} rule in both directions and {@code isAttackable}.
     *
     * @param attacker attacking player
     * @param target   candidate
     */
    public static boolean canTarget(ServerPlayer attacker, LivingEntity target) {
        QuantumJudgmentUnit custom = configuredUnit(attacker.getMainHandItem());
        if (custom == null || target == null) {
            return false;
        }
        return isLegalTarget(attacker, target) && allows(custom, classify(target));
    }

    private static List<LivingEntity> plan(ServerLevel level, ServerPlayer attacker) {
        QuantumJudgmentUnit custom = configuredUnit(attacker.getMainHandItem());
        if (custom == null) {
            return List.of();
        }
        Vec3 eye = attacker.getEyePosition();
        Vec3 look = attacker.getLookAngle();
        //A charge without a usable look direction reaches nothing at all
        if (!isUsableVector(look)) {
            return List.of();
        }
        Vec3 direction = look.normalize();
        double range = QuantumJudgmentUnit.RANGE;
        double cosLimit = Math.cos(Math.toRadians(QuantumJudgmentUnit.CONE_HALF_ANGLE_DEGREES));
        //The native candidate query is box based. It is only a first pass for ordinary single-box entities: a multi-part
        //parent may lie outside this box while one of its real parts reaches into the cone, so every multi-part parent of the
        //level is inspected through its real parts as well.
        double queryRadius = range + 1.0D;
        AABB search = new AABB(eye.x - queryRadius, eye.y - queryRadius, eye.z - queryRadius, eye.x + queryRadius,
              eye.y + queryRadius, eye.z + queryRadius);
        Set<LivingEntity> roots = new HashSet<>();
        for (Entity candidate : level.getEntities(attacker, search, candidate -> candidate instanceof LivingEntity)) {
            if (candidate instanceof LivingEntity living) {
                roots.add(living);
            }
        }
        for (Entity entity : level.getAllEntities()) {
            if (!(entity instanceof LivingEntity living) || !living.isMultipartEntity()) {
                continue;
            }
            PartEntity<?>[] parts = living.getParts();
            if (parts == null) {
                continue;
            }
            for (PartEntity<?> part : parts) {
                if (part == null) {
                    continue;
                }
                AABB partBox = part.getBoundingBox();
                if (partBox != null && partBox.getSize() > 0.0D && closestDistance(partBox, eye) <= range) {
                    //A real part of this parent is reachable, even when the parent box itself is outside the query
                    roots.add(living);
                    break;
                }
            }
        }
        List<Contact> contacts = new ArrayList<>(roots.size());
        for (LivingEntity root : roots) {
            if (root == attacker || !isLegalTarget(attacker, root) || !allows(custom, classify(root))) {
                continue;
            }
            if (root.isMultipartEntity()) {
                PartEntity<?>[] parts = root.getParts();
                if (parts == null) {
                    //A multi-part entity is only ever attacked through its real parts, never through the parent box
                    continue;
                }
                for (PartEntity<?> part : parts) {
                    if (part == null) {
                        continue;
                    }
                    AABB box = part.getBoundingBox();
                    if (box == null || box.getSize() <= 0.0D) {
                        continue;
                    }
                    Contact contact = contact(level, attacker, eye, direction, range, cosLimit, box, root);
                    if (contact != null) {
                        contacts.add(contact);
                    }
                }
            } else {
                AABB box = root.getBoundingBox();
                if (box == null || box.getSize() <= 0.0D) {
                    continue;
                }
                Contact contact = contact(level, attacker, eye, direction, range, cosLimit, box, root);
                if (contact != null) {
                    contacts.add(contact);
                }
            }
        }
        return finishPlan(contacts);
    }

    /**
     * Sorts the real contacts by distance and entity id, merges the parts of one parent and keeps at most
     * {@value QuantumJudgmentUnit#MAX_TARGETS} targets.
     */
    private static List<LivingEntity> finishPlan(List<Contact> contacts) {
        contacts.sort(Comparator.comparingDouble(Contact::distance).thenComparingInt(contact -> contact.entity().getId()));
        Set<LivingEntity> planned = new HashSet<>();
        List<LivingEntity> targets = new ArrayList<>(contacts.size());
        for (Contact contact : contacts) {
            if (targets.size() >= QuantumJudgmentUnit.MAX_TARGETS) {
                break;
            }
            if (planned.add(contact.entity())) {
                targets.add(contact.entity());
            }
        }
        return targets;
    }

    /**
     * {@return the real contact of one hitbox with the verdict cone and its distance, or {@code null} when the box is not
     * reached visibly}.
     *
     * <p>The contact is the <em>nearest feasible point</em> of the real, uninflated box - not the nearest point of an
     * approximate bounding volume and not a corner sample - see {@link #nearestContact}. The range is a hard rejection of a
     * candidate that lies farther away than the verdict reaches; the box is never inflated to the range sphere.
     */
    @Nullable
    private static Contact contact(ServerLevel level, ServerPlayer attacker, Vec3 eye, Vec3 direction, double range,
          double cosLimit, AABB box, LivingEntity root) {
        if (closestDistance(box, eye) > range) {
            //The whole box is farther away than the verdict can reach
            return null;
        }
        Vec3 contact = nearestContact(box, eye, direction, range, cosLimit);
        if (contact == null) {
            return null;
        }
        double distance = contact.distanceTo(eye);
        if (distance > range) {
            return null;
        }
        if (!isVisible(level, attacker, eye, contact)) {
            return null;
        }
        return new Contact(root, distance);
    }

    /**
     * {@return the nearest point of the box to the eye}.
     */
    private static Vec3 nearestPoint(AABB box, Vec3 point) {
        return new Vec3(clamp(point.x, box.minX, box.maxX), clamp(point.y, box.minY, box.maxY),
              clamp(point.z, box.minZ, box.maxZ));
    }

    /**
     * Tolerance used by every feasibility test of the contact search. It only absorbs floating point noise of the native box
     * coordinates; the contact itself is still verified with the real bounds, the real cone and the real range.
     */
    private static final double CONTACT_EPSILON = 1.0E-7D;

    /**
     * {@return the nearest feasible point of the box for this cone and range, or {@code null} when they do not meet}.
     *
     * <p>With the eye translated to the origin, let {@code d} be the normalized look direction, {@code c} the cosine and
     * {@code s} the sine of the half angle. The cone is the convex set {@code d.p >= c*|p|, |p| <= range}. The nearest feasible
     * point of a convex box is found by exhausting the possible active constraint sets of that convex optimisation:
     * <ol>
     * <li>the unconstrained nearest point of the box to the origin, which is feasible exactly when the eye already looks at a
     * part of the box inside the cone,</li>
     * <li>for each of the six box faces, the nearest point of the cone <em>boundary</em> that lies on that face: on the
     * boundary circle the coordinate along one face axis is {@code r * q_i}, so minimising {@code r} means maximising
     * {@code q_i}. Projecting the face axis into the plane perpendicular to {@code d} gives {@code q = c*d + sign*s*u/|u|}; the
     * candidate is {@code (a/q_i) * q} for a finite positive {@code r = a/q_i},</li>
     * <li>for each of the twelve box edges, both roots of the quadratic boundary equation of the edge and the shortest
     * unconstrained edge point and both end points, which covers the cone boundary meeting two or more faces,</li>
     * <li>the eight box vertices, as the remaining end points of the edges.</li>
     * </ol>
     * Every candidate is validated against the real box bounds, the cone inequality and the range with {@link #CONTACT_EPSILON}
     * of numeric tolerance, and the nearest valid one is returned. Degenerate directions (a face axis parallel to the look
     * direction) fall back to a deterministic perpendicular basis, and an axis point of the origin is only used when the box
     * really contains the eye.
     *
     * @param box       real uninflated box
     * @param eye       origin of the cone
     * @param direction normalized look direction
     * @param range     maximum distance
     * @param cosLimit  cosine of the half angle
     */
    @Nullable
    private static Vec3 nearestContact(AABB box, Vec3 eye, Vec3 direction, double range, double cosLimit) {
        double sinLimit = Math.sqrt(Math.max(0.0D, 1.0D - cosLimit * cosLimit));
        AABB local = new AABB(box.minX - eye.x, box.minY - eye.y, box.minZ - eye.z, box.maxX - eye.x, box.maxY - eye.y,
              box.maxZ - eye.z);
        Vec3 best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        //1. The unconstrained nearest point of the box to the origin
        Vec3 closest = nearestPoint(local, Vec3.ZERO);
        if (isFeasible(closest, direction, range, cosLimit)) {
            best = closest;
            bestDistance = closest.length();
        }
        //2. One active box face with the cone boundary
        for (int axis = 0; axis < 3; axis++) {
            double low = coordinate(axis, local.minX, local.minY, local.minZ);
            double high = coordinate(axis, local.maxX, local.maxY, local.maxZ);
            double component = coordinate(axis, direction.x, direction.y, direction.z);
            Vec3 tangent = perpendicularAxis(axis, direction);
            for (int side = 0; side < 2; side++) {
                double plane = side == 0 ? low : high;
                Vec3 candidate = tangent == null ? null : faceContact(plane, axis, tangent, direction, cosLimit, sinLimit,
                      local, range);
                if (candidate != null) {
                    double distance = candidate.length();
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        //3. Two active box faces: the cone boundary crosses the twelve edges
        for (int axis = 0; axis < 3; axis++) {
            Vec3 unit = unitAxis(axis);
            for (int first = 0; first < 3; first++) {
                if (first == axis) {
                    continue;
                }
                int second = 3 - axis - first;
                for (int firstSide = 0; firstSide < 2; firstSide++) {
                    for (int secondSide = 0; secondSide < 2; secondSide++) {
                        double firstPlane = coordinate(first, firstSide == 0 ? local.minX : local.maxX,
                              firstSide == 0 ? local.minY : local.maxY, firstSide == 0 ? local.minZ : local.maxZ);
                        double secondPlane = coordinate(second, secondSide == 0 ? local.minX : local.maxX,
                              secondSide == 0 ? local.minY : local.maxY, secondSide == 0 ? local.minZ : local.maxZ);
                        Vec3 base = withCoordinate(withCoordinate(Vec3.ZERO, first, firstPlane), second, secondPlane);
                        Vec3 edge = edgeContact(base, unit, axis, direction, cosLimit, local, range);
                        if (edge != null) {
                            double distance = edge.length();
                            if (distance < bestDistance) {
                                best = edge;
                                bestDistance = distance;
                            }
                        }
                    }
                }
            }
        }
        //4. The eight vertices cover the cone boundary meeting three faces
        for (int corner = 0; corner < 8; corner++) {
            Vec3 vertex = new Vec3((corner & 1) == 0 ? local.minX : local.maxX,
                  (corner & 2) == 0 ? local.minY : local.maxY, (corner & 4) == 0 ? local.minZ : local.maxZ);
            if (isFeasible(vertex, direction, range, cosLimit)) {
                double distance = vertex.length();
                if (distance < bestDistance) {
                    best = vertex;
                    bestDistance = distance;
                }
            }
        }
        return best == null ? null : best.add(eye);
    }

    /**
     * {@return the candidate of one box face on the cone boundary, or {@code null}}.
     *
     * <p>On the boundary circle the face coordinate is {@code r * q_i}, so the nearest boundary point of this face along the
     * cone maximises {@code q_i}. The direction {@code q = c*d + sign*s*u/|u|} does exactly that, and the candidate is the
     * point on that direction whose face coordinate equals the plane.
     */
    @Nullable
    private static Vec3 faceContact(double plane, int axis, Vec3 unitPerpendicular, Vec3 direction, double cosLimit,
          double sinLimit, AABB local, double range) {
        double sign = Math.signum(plane);
        if (sign == 0.0D) {
            //The face lies on the eye plane: the origin is only a contact when the box contains it, which step 1 decided
            return null;
        }
        Vec3 q = direction.scale(cosLimit).add(unitPerpendicular.scale(sign * sinLimit));
        double qi = coordinate(axis, q.x, q.y, q.z);
        if (!(Math.abs(qi) > 1.0E-9D) || !Double.isFinite(qi)) {
            return null;
        }
        double r = plane / qi;
        if (!(r > 0.0D) || !Double.isFinite(r)) {
            return null;
        }
        Vec3 candidate = q.scale(r);
        if (!isFeasible(candidate, direction, range, cosLimit)) {
            return null;
        }
        return isInside(candidate, local) ? candidate : null;
    }

    /**
     * {@return the nearest feasible candidate on one box edge, or {@code null}}.
     *
     * <p>The edge keeps two coordinates fixed and moves along {@code axis}. Substituting that line into the boundary equation
     * {@code (d.p)^2 - c^2 * (p.p) = 0} gives a quadratic in the edge parameter; both real roots inside the edge segment, the
     * unconstrained shortest point of the edge and both end points are the candidates of this edge.
     */
    @Nullable
    private static Vec3 edgeContact(Vec3 base, Vec3 unit, int axis, Vec3 direction, double cosLimit, AABB local,
          double range) {
        double component = coordinate(axis, direction.x, direction.y, direction.z);
        double low = coordinate(axis, local.minX, local.minY, local.minZ);
        double high = coordinate(axis, local.maxX, local.maxY, local.maxZ);
        Vec3 best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        //The edge base has a zero coordinate on its own axis, so the edge point norm is |base|^2 + t^2 and its unconstrained
        //minimum is t = 0, clamped into the edge segment. Using a look-direction projection here would not be that minimum.
        double shortestParameter = clamp(0.0D, low, high);
        Vec3 shortest = unit.scale(shortestParameter).add(base);
        if (isFeasible(shortest, direction, range, cosLimit)) {
            best = shortest;
            bestDistance = shortest.length();
        }
        //Both end points of the edge
        for (int end = 0; end < 2; end++) {
            Vec3 vertex = unit.scale(end == 0 ? low : high).add(base);
            if (isFeasible(vertex, direction, range, cosLimit) && vertex.length() < bestDistance) {
                best = vertex;
                bestDistance = vertex.length();
            }
        }
        //Both roots of the cone boundary equation on this edge
        double baseDot = direction.dot(base);
        double cSquared = cosLimit * cosLimit;
        double a = component * component - cSquared;
        double b = 2.0D * component * baseDot;
        double c = baseDot * baseDot - cSquared * base.dot(base);
        if (Math.abs(a) <= 1.0E-12D) {
            //A linear boundary equation: the edge is (nearly) parallel to the cone boundary
            if (Math.abs(b) > 1.0E-12D) {
                Vec3 root = unit.scale(-c / b).add(base);
                best = nearerEdgeCandidate(best, bestDistance, root, axis, low, high, direction, range, cosLimit);
            }
        } else {
            double discriminant = b * b - 4.0D * a * c;
            if (discriminant >= -CONTACT_EPSILON) {
                double root = Math.sqrt(Math.max(0.0D, discriminant));
                Vec3 first = unit.scale((-b - root) / (2.0D * a)).add(base);
                best = nearerEdgeCandidate(best, bestDistance, first, axis, low, high, direction, range, cosLimit);
                bestDistance = best == null ? Double.POSITIVE_INFINITY : best.length();
                Vec3 second = unit.scale((-b + root) / (2.0D * a)).add(base);
                best = nearerEdgeCandidate(best, bestDistance, second, axis, low, high, direction, range, cosLimit);
            }
        }
        return best;
    }

    /**
     * {@return the nearer of the current edge candidate and one boundary root, or the current candidate when the root is
     * outside the segment or infeasible}.
     */
    @Nullable
    private static Vec3 nearerEdgeCandidate(@Nullable Vec3 best, double bestDistance, Vec3 candidate, int axis, double low,
          double high, Vec3 direction, double range, double cosLimit) {
        double parameter = coordinate(axis, candidate.x, candidate.y, candidate.z);
        if (parameter < low - CONTACT_EPSILON || parameter > high + CONTACT_EPSILON
              || !isFeasible(candidate, direction, range, cosLimit)) {
            return best;
        }
        return candidate.length() < bestDistance ? candidate : best;
    }

    /**
     * {@return whether a point lies inside the cone and inside the range, with numeric tolerance}.
     */
    private static boolean isFeasible(Vec3 point, Vec3 direction, double range, double cosLimit) {
        double lengthSquared = point.lengthSqr();
        if (!Double.isFinite(lengthSquared) || lengthSquared > (range + CONTACT_EPSILON) * (range + CONTACT_EPSILON)) {
            return false;
        }
        double length = Math.sqrt(lengthSquared);
        if (length <= CONTACT_EPSILON) {
            //The eye itself is only a contact of a box that contains it
            return true;
        }
        double along = direction.dot(point);
        if (along < -CONTACT_EPSILON) {
            return false;
        }
        return along >= cosLimit * length - CONTACT_EPSILON;
    }

    /**
     * {@return whether the point lies inside the box, with numeric tolerance}.
     */
    private static boolean isInside(Vec3 point, AABB box) {
        return point.x >= box.minX - CONTACT_EPSILON && point.x <= box.maxX + CONTACT_EPSILON
              && point.y >= box.minY - CONTACT_EPSILON && point.y <= box.maxY + CONTACT_EPSILON
              && point.z >= box.minZ - CONTACT_EPSILON && point.z <= box.maxZ + CONTACT_EPSILON;
    }

    /**
     * {@return the deterministic unit direction perpendicular to the look direction for a face axis, or {@code null}}.
     *
     * <p>For an axis parallel to the look direction the projection vanishes; a deterministic perpendicular then stands in, so
     * the candidate construction never divides by zero.
     */
    @Nullable
    private static Vec3 perpendicularAxis(int axis, Vec3 direction) {
        double component = coordinate(axis, direction.x, direction.y, direction.z);
        Vec3 unit = unitAxis(axis).subtract(direction.scale(component));
        if (unit.lengthSqr() > 1.0E-10D) {
            return unit.normalize();
        }
        Vec3 helper = Math.abs(direction.y) < 0.9D ? new Vec3(0.0D, 1.0D, 0.0D) : new Vec3(1.0D, 0.0D, 0.0D);
        Vec3 fallback = direction.cross(helper);
        return fallback.lengthSqr() > 1.0E-10D ? fallback.normalize() : null;
    }

    private static Vec3 unitAxis(int axis) {
        return axis == 0 ? new Vec3(1.0D, 0.0D, 0.0D) : axis == 1 ? new Vec3(0.0D, 1.0D, 0.0D)
              : new Vec3(0.0D, 0.0D, 1.0D);
    }

    private static double coordinate(int axis, double x, double y, double z) {
        return axis == 0 ? x : axis == 1 ? y : z;
    }

    private static Vec3 withCoordinate(Vec3 point, int axis, double value) {
        return axis == 0 ? new Vec3(value, point.y, point.z) : axis == 1 ? new Vec3(point.x, value, point.z)
              : new Vec3(point.x, point.y, value);
    }

    private static double closestDistance(AABB box, Vec3 point) {
        return nearestPoint(box, point).distanceTo(point);
    }

    /**
     * {@return whether nothing solid stands between the eye and the contact point}.
     */
    private static boolean isVisible(ServerLevel level, ServerPlayer attacker, Vec3 eye, Vec3 contact) {
        if (eye.distanceToSqr(contact) <= 1.0E-9D) {
            return true;
        }
        BlockHitResult hit = level.clip(new ClipContext(eye, contact, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
              attacker));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(contact) <= 1.0E-6D;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Legality
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * {@return whether this entity may be the target of the verdict of this attacker, independent of the category filters}.
     *
     * @param attacker attacking player
     * @param target   candidate
     */
    public static boolean isLegalTarget(ServerPlayer attacker, LivingEntity target) {
        if (target == null || target == attacker || target.isRemoved() || !target.isAlive() || target.isDeadOrDying()) {
            return false;
        }
        if (!attacker.isAlive() || attacker.isRemoved() || attacker.isSpectator()) {
            return false;
        }
        if (!target.isAttackable()) {
            return false;
        }
        if (isAllied(attacker, target)) {
            return false;
        }
        if (!belongsNeitherTo(attacker, target)) {
            return false;
        }
        if (target instanceof Player other) {
            return canOppose(attacker, other);
        }
        return true;
    }

    /**
     * {@return whether the verdict may kill this player}.
     *
     * <p>A player has to be a live server player of the same level, not creative, spectator or invulnerable, and the server has
     * to allow PvP while both directions of the native {@code canHarmPlayer} rule allow the kill. A spawn protected player is
     * protected until the native protection expired.
     *
     * @param attacker attacking player
     * @param other    player candidate
     */
    public static boolean canOppose(ServerPlayer attacker, Player other) {
        if (other == attacker || other.isRemoved() || !other.isAlive() || other.isDeadOrDying()) {
            return false;
        }
        if (!(other instanceof ServerPlayer victim) || victim.level() != attacker.level()) {
            return false;
        }
        GameType gameType = victim.gameMode.getGameModeForPlayer();
        if (gameType == GameType.CREATIVE || gameType == GameType.SPECTATOR || other.getAbilities().invulnerable) {
            return false;
        }
        if (victim.isSpectator() || victim.isInvulnerable()) {
            return false;
        }
        if (((QuantumExecutionSpawnAccessor) victim).getSpawnInvulnerableTime() > 0) {
            //Native spawn protection is a separate private timer that isInvulnerableTo does not inspect
            return false;
        }
        //Ordinary source-aware invulnerability of the native hurt path: a normal player attack and the generic kill source
        //that carries this attacker. This never calls hurt, so asking the question cannot damage the candidate.
        DamageSource attack = victim.damageSources().playerAttack(attacker);
        if (victim.isInvulnerableTo(attack)) {
            return false;
        }
        DamageSource kill = victim.damageSources().source(DamageTypes.GENERIC_KILL, attacker);
        if (victim.isInvulnerableTo(kill)) {
            return false;
        }
        MinecraftServer server = attacker.getServer();
        if (server == null || !server.isPvpAllowed()) {
            return false;
        }
        return other.canHarmPlayer(attacker) && attacker.canHarmPlayer(other);
    }

    private static boolean isAllied(Player attacker, LivingEntity target) {
        //Both directions matter: a team relation is not necessarily symmetric between the two entity implementations
        if (attacker.isAlliedTo(target) || target.isAlliedTo(attacker)) {
            return true;
        }
        //The scoreboard team relation is still excluded independently of the native friendly-fire setting
        Team ownTeam = attacker.getTeam();
        return ownTeam != null && ownTeam.isAlliedTo(target.getTeam());
    }

    /**
     * {@return whether this owned entity belongs neither to the attacker nor to an ally of the attacker}.
     *
     * <p>An owner that is online is resolved directly. An owner that is offline or in another dimension is resolved through the
     * native profile cache and the scoreboard team of that name, so an allied pet can never be struck just because its owner is
     * not loaded.
     */
    private static boolean belongsNeitherTo(Player attacker, LivingEntity target) {
        if (!(target instanceof OwnableEntity ownable)) {
            return true;
        }
        UUID owner = ownable.getOwnerUUID();
        if (owner == null) {
            return true;
        }
        if (owner.equals(attacker.getUUID())) {
            return false;
        }
        MinecraftServer server = attacker.getServer();
        if (server == null) {
            return true;
        }
        ServerPlayer ownerPlayer = server.getPlayerList().getPlayer(owner);
        if (ownerPlayer != null) {
            return !isAllied(attacker, ownerPlayer);
        }
        Team ownTeam = attacker.getTeam();
        if (ownTeam != null) {
            //Offline and other-dimension owners may be tracked by their UUID string on the scoreboard
            PlayerTeam ownerTeam = server.getScoreboard().getPlayersTeam(owner.toString());
            if (ownerTeam != null && ownTeam.isAlliedTo(ownerTeam)) {
                return false;
            }
        }
        if (server.getProfileCache() != null) {
            var profile = server.getProfileCache().get(owner);
            if (profile.isPresent()) {
                PlayerTeam ownerTeam = server.getScoreboard().getPlayersTeam(profile.get().getName());
                if (ownerTeam != null && ownTeam != null && ownTeam.isAlliedTo(ownerTeam)) {
                    return false;
                }
            }
        }
        return true;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Release
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Ends the charge of this player: validates the session again, charges, strikes and settles.
     *
     * <p>The native remaining use ticks are authoritative for the charge time, so a server tick that passed while the native
     * use did not tick can never fake a completed charge.
     *
     * @param player             releasing player
     * @param remainingUseTicks  native remaining use ticks of the release
     *
     * @return the honest outcome of this release
     */
    static ChargeResult releaseCharge(ServerPlayer player, int remainingUseTicks) {
        Session session = player == null ? null : SESSIONS.get(player);
        if (session == null) {
            return ChargeResult.NOT_ACTIVE;
        }
        SESSIONS.remove(player);
        try {
            if (!session.stillValid(player)) {
                //The pinned sword, player, level, enabled config or native use changed: no fallback
                return ChargeResult.CANCELLED;
            }
            if (session.usedTicks(remainingUseTicks) < QuantumJudgmentUnit.CHARGE_TICKS) {
                return ChargeResult.TOO_SHORT;
            }
            return releaseVerdict(player, session);
        } finally {
            //Central end of every release: also the early, invalid, empty and failed releases cancel the visual action
            endVisuals(player, session);
            stopUse(player, session);
        }
    }

    /**
     * Releases the verdict of this unit.
     *
     * <p>The plan is built before anything is paid, so a failing target selection can never lose a fee. The whole fixed price
     * is then prepaid from the exact native energy container handle the payment was extracted from; no target is touched
     * before the full fixed amount succeeded. Each planned target is captured as a cut <em>before</em> its native death, and
     * the captured cut of a target is only added when that death was natively confirmed. At least one confirmed death latches
     * the commitment immediately, so a later target that throws can neither refund the committed work nor skip the cooldown
     * and the release effect. The commitment is settled in {@code finally}: a committed release applies the native item
     * cooldown once, sends exactly one visual commit and shows the release effect once, a release without a confirmed death
     * returns exactly the amount that was really extracted to the live balance of that same paid container handle.
     */
    private static ChargeResult releaseVerdict(ServerPlayer player, Session session) {
        QuantumJudgmentUnit custom = configuredUnit(session.stack);
        if (custom == null) {
            //The unit disappeared or was disabled while the session ended: no silent fallback
            return ChargeResult.CANCELLED;
        }
        if (player.getMainHandItem() != session.stack) {
            return ChargeResult.CANCELLED;
        }
        if (player.getCooldowns().isOnCooldown(session.stack.getItem())) {
            return ChargeResult.CANCELLED;
        }
        //Planning only reads targets: it mutates nothing, so it is done before the payment instead of inside the money scope
        List<LivingEntity> targets = plan(session.level, player);
        Payment payment = prepay(session.stack, QuantumJudgmentUnit.ENERGY_COST);
        if (payment == null) {
            //The full amount could not be paid, so no target is touched
            return ChargeResult.NO_ENERGY;
        }
        boolean committed = false;
        //Cut geometry is captured from the live target BEFORE its native death mutates it; only a confirmed death sends it
        List<QuantumCutPayload> cuts = new ArrayList<>();
        try {
            for (LivingEntity target : targets) {
                if (target.isRemoved() || !target.isAlive() || target.isDeadOrDying()) {
                    continue;
                }
                //A failing snapshot never skips the death of its target: a missing cut only means fewer visual cuts
                QuantumCutPayload cut = visualSnapshot(player, target);
                try {
                    QuantumExecutionDeathLogic.Outcome outcome = QuantumExecutionDeathLogic.execute(player, target);
                    if (outcome == QuantumExecutionDeathLogic.Outcome.CONFIRMED) {
                        //Latch per confirmed target: an earlier death stays paid even when a later target fails
                        committed = true;
                        if (cut != null) {
                            cuts.add(cut);
                        }
                    }
                } catch (RuntimeException exception) {
                    //A refused native death of one target is not a reason to undo the deaths that already happened
                    LOGGER.warn("Quantum verdict failed on one target of {}", player.getName().getString(), exception);
                }
            }
        } finally {
            if (committed) {
                //Success settlement runs before an unconfirmed Error may propagate out of this release
                player.getCooldowns().addCooldown(session.stack.getItem(), QuantumJudgmentUnit.COOLDOWN_TICKS);
                //Exactly one commit for any confirmed death, even when a later target threw an Error: the facade clears its
                //own state first, so the outer cancel of this release is a no-op afterwards
                visualCommitted(player, List.copyOf(cuts));
            } else {
                refund(payment);
            }
        }
        if (!committed) {
            return targets.isEmpty() ? ChargeResult.EMPTY : ChargeResult.REFUNDED;
        }
        return ChargeResult.COMMITTED;
    }

    /**
     * Simulates then extracts the fixed price from the current native energy container and verifies that exactly the whole
     * amount was extracted.
     *
     * <p>No melee amplification reservation is involved: this ability is not a melee hit, so it must not reserve or pay an
     * imaginary amplification cost. Nothing is mutated before the simulation proved the full amount, and an anomalous
     * partial extraction is returned immediately to the same handle instead of being kept or replaced by newly created energy.
     *
     * @param stack weapon stack
     * @param cost  full price
     *
     * @return the paid container handle with the amount that was really extracted, or {@code null} when nothing was paid
     */
    @Nullable
    private static Payment prepay(ItemStack stack, long cost) {
        IEnergyContainer energy = StorageUtils.getEnergyContainer(stack, 0);
        if (energy == null) {
            return null;
        }
        if (energy.extract(cost, Action.SIMULATE, AutomationType.MANUAL) != cost) {
            return null;
        }
        long extracted = energy.extract(cost, Action.EXECUTE, AutomationType.MANUAL);
        if (extracted != cost) {
            if (extracted > 0L) {
                refund(new Payment(energy, extracted));
            }
            return null;
        }
        return new Payment(energy, extracted);
    }

    /**
     * Adds the amount that was really extracted back to the live balance of the exact container handle that paid it.
     *
     * <p>The refund is contractual: exactly the paid handle is written, so no other energy object is reacquired and an
     * intermediate recharge or spend of that container is preserved instead of being overwritten by an old balance snapshot.
     * The written value is {@code current + prepaid} and never more than the amount that was really taken. The Atomic Edge uses
     * {@code ComponentBackedNoClampEnergyContainer}, whose {@code setEnergy} stores the value unchanged, so a refused target
     * whose handler filled the weapon to maximum cannot swallow the refund.
     *
     * @param payment paid handle and the exact amount that was extracted from it
     */
    private static void refund(Payment payment) {
        long amount = payment.amount();
        if (amount <= 0L) {
            return;
        }
        IEnergyContainer energy = payment.container();
        long current = energy.getEnergy();
        energy.setEnergy(current + amount);
    }

    /**
     * Ends the native use of the exact stack this session pinned, so no pose of an invalid session survives.
     */
    private static void stopUse(ServerPlayer player, Session session) {
        if (player.isUsingItem() && player.getUseItem() == session.stack) {
            player.stopUsingItem();
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Visual facade
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Starts the release animation of a freshly opened verdict charge.
     *
     * <p>Every call of the visual facade is isolated: the animation is a presentation of the session and a failing
     * presentation must never change what the verdict does. The charge session itself is already opened at this point.
     *
     * @param player charging player
     */
    private static void visualStart(ServerPlayer player) {
        if (player == null) {
            return;
        }
        try {
            QuantumVisuals.start(player);
        } catch (Throwable throwable) {
            LOGGER.warn("Quantum visual start failed for {}", player.getName().getString(), throwable);
        }
    }

    /**
     * Ends the visual action of one session.
     *
     * <p>The cancel of the facade is idempotent, which is what makes the outer cancel after a successful commit a no-op.
     *
     * @param player  player of the session, may be {@code null}
     * @param session removed session, may be {@code null}
     */
    private static void endVisuals(@Nullable ServerPlayer player, @Nullable Session session) {
        if (player == null || session == null) {
            return;
        }
        try {
            QuantumVisuals.cancel(player);
        } catch (Throwable throwable) {
            LOGGER.warn("Quantum visual cancel failed for {}", player.getName().getString(), throwable);
        }
    }

    /**
     * Captures the pre-death cut of one planned target.
     *
     * <p>The snapshot is taken before {@code QuantumExecutionDeathLogic.execute(player, target)} mutates or removes the
     * target, so the cut geometry is the geometry the target really had when the verdict reached it. A failing snapshot
     * returns {@code null} and never prevents the death attempt of that target.
     *
     * @param player attacking player
     * @param target planned target, still alive
     *
     * @return the captured cut, or {@code null} when the snapshot failed
     */
    @Nullable
    private static QuantumCutPayload visualSnapshot(ServerPlayer player, LivingEntity target) {
        try {
            return QuantumVisuals.snapshot(player, target);
        } catch (Throwable throwable) {
            LOGGER.warn("Quantum cut snapshot failed for {}", player.getName().getString(), throwable);
            return null;
        }
    }

    /**
     * Sends the single commit of a successful release. The facade removes its own state first, so the outer cancel of this
     * release cannot end a committed action.
     *
     * @param player attacking player
     * @param cuts   pre-death cuts of the confirmed targets, possibly empty
     */
    private static void visualCommitted(ServerPlayer player, List<QuantumCutPayload> cuts) {
        try {
            QuantumVisuals.committed(player, cuts);
        } catch (Throwable throwable) {
            LOGGER.warn("Quantum visual commit failed for {}", player.getName().getString(), throwable);
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Shared helpers
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * {@return the configured quantum unit of this exact stack, or {@code null} when the verdict cannot be used}.
     *
     * <p>Only an installed and enabled quantum unit is returned, so a disabled unit never allows a verdict. The router
     * uses this exact check to decide whether the main hand stack offers the quantum active ability at all; the unit is
     * quantum-only and has no selected ability or mode that could be resolved instead.
     *
     * @param stack main hand stack
     */
    @Nullable
    static QuantumJudgmentUnit configuredUnit(ItemStack stack) {
        if (!(stack.getItem() instanceof AtomicEdgeItem edge)) {
            return null;
        }
        IModule<QuantumJudgmentUnit> module = edge.getEnabledModule(stack, ArmoryModules.QUANTUM_JUDGMENT_UNIT);
        return module == null ? null : module.getCustomInstance();
    }

    /**
     * {@return whether a quantum unit is installed on this exact stack, regardless of its enabled state}.
     *
     * @param stack main hand stack
     */
    static boolean hasQuantumModule(ItemStack stack) {
        return quantumModule(stack) != null;
    }

    /**
     * {@return the installed quantum module of this exact stack regardless of its enabled state, or {@code null}}.
     *
     * @param stack main hand stack
     */
    @Nullable
    private static IModule<QuantumJudgmentUnit> quantumModule(ItemStack stack) {
        if (!(stack.getItem() instanceof AtomicEdgeItem edge)) {
            return null;
        }
        IModuleContainer container = edge.moduleContainer(stack);
        return container == null ? null : container.get(ArmoryModules.QUANTUM_JUDGMENT_UNIT);
    }

    /**
     * {@return the current native enabled config object of the installed quantum unit, or {@code null}}.
     *
     * <p>The object identity is the revision proof of the session: a native config change replaces the config object even
     * when the new value equals the old one.
     *
     * @param stack main hand stack
     */
    @Nullable
    private static ModuleConfig<Boolean> enabledConfig(ItemStack stack) {
        IModule<QuantumJudgmentUnit> module = quantumModule(stack);
        return module == null ? null : module.getConfig(ModuleConfig.ENABLED_KEY);
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    private static boolean isUsableVector(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z)
              && vector.lengthSqr() > 1.0E-6D;
    }

    /**
     * One pinned charge session.
     *
     * <p>The session belongs to one exact player instance ({@link ServerPlayer} identity, not entity id), one exact sword
     * stack object, one level and the native enabled config object that proves the revision history of the unit. A disable and
     * re-enable produces a new native config object, so the session stays invalid even though the current value equals the
     * pinned value.
     */
    private static final class Session {

        private final ServerPlayer owner;
        private final ServerLevel level;
        private final ItemStack stack;
        private final ModuleConfig<Boolean> enabledConfig;
        private int ticks;

        private Session(ServerPlayer owner, ServerLevel level, ItemStack stack, ModuleConfig<Boolean> enabledConfig) {
            this.owner = owner;
            this.level = level;
            this.stack = stack;
            this.enabledConfig = enabledConfig;
        }

        /**
         * {@return the number of server player ticks this session has been charging, used for the charge effect}.
         */
        private int elapsedTicks() {
            return ticks;
        }

        /**
         * {@return the native elapsed use time of this release}.
         *
         * @param remainingUseTicks native remaining use ticks reported by the release callback
         */
        private int usedTicks(int remainingUseTicks) {
            return Math.max(0, QuantumJudgmentUnit.USE_DURATION - remainingUseTicks);
        }

        private void tick() {
            ticks++;
        }

        /**
         * {@return whether every pinned identity of this session is still the live state of this player}.
         *
         * <p>This is the single invalidation point: player instance, sword stack, level, the native use, and the enabled config
         * identity and value of the quantum unit are all re-read. Filter configs are intentionally not part of this check
         * because they may be edited while charging and are re-read at release.
         */
        private boolean stillValid(ServerPlayer player) {
            if (player != owner || player.isRemoved() || !player.isAlive() || player.isDeadOrDying()) {
                return false;
            }
            if (player.level() != level || !(player.level() instanceof ServerLevel)) {
                return false;
            }
            if (player.getMainHandItem() != stack || !player.isUsingItem() || player.getUseItem() != stack) {
                return false;
            }
            if (player.getCooldowns().isOnCooldown(stack.getItem())) {
                return false;
            }
            ModuleConfig<Boolean> currentEnabled = QuantumJudgmentCombat.enabledConfig(stack);
            if (currentEnabled != enabledConfig || !Boolean.TRUE.equals(currentEnabled.get())) {
                //The unit was removed, disabled, or was re-enabled after being disabled
                return false;
            }
            return configuredUnit(stack) != null;
        }
    }

    /**
     * Outcome of one release.
     */
    public enum ChargeResult {
        /**
         * No session existed.
         */
        NOT_ACTIVE,
        /**
         * The charge was shorter than the required time.
         */
        TOO_SHORT,
        /**
         * A pinned identity became invalid; nothing was paid or shown.
         */
        CANCELLED,
        /**
         * The weapon could not pay the whole price; no target was touched.
         */
        NO_ENERGY,
        /**
         * The release paid, reached no target and got the prepayment back.
         */
        EMPTY,
        /**
         * The release paid, reached targets but confirmed no death, and got the prepayment back.
         */
        REFUNDED,
        /**
         * At least one death was natively confirmed; the price was kept and the cooldown was applied.
         */
        COMMITTED
    }

    /**
     * One planned contact of one hitbox.
     */
    private record Contact(LivingEntity entity, double distance) {
    }

    /**
     * One completed prepayment: the exact container handle that paid it and the exact amount that was really extracted.
     *
     * <p>Only exists to carry those two values to the refund of the same handle; it is not an escrow.
     */
    private record Payment(IEnergyContainer container, long amount) {
    }
}
