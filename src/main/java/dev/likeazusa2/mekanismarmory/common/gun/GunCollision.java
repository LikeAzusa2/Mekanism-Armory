package dev.likeazusa2.mekanismarmory.common.gun;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.entity.PartEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Geometry helper of every rifle shot: root identity of multipart entities and the swept nearest-hit search.
 *
 * <p>The search is deliberately performed over the exact segment a shot really travelled this tick instead of over the
 * movement vector of an entity box. A rifle round can cross several blocks in one tick, so a box based search would tunnel
 * through thin walls and small entities; the swept segment can not. Both the block clip and the entity clip work on the same
 * segment, and the nearer of the two wins, which is why a projectile that stops on a wall can never also hit an entity that
 * stands behind that wall, and a projectile that hits an entity in front of a wall reports the entity.
 *
 * <p>The block clip never crosses terrain that is not loaded. The segment is walked chunk by chunk, and the clip of one
 * step is truncated just before the next chunk boundary. The next chunk is only entered when {@link Level#hasChunk(int, int)}
 * says it is loaded, so no clip and no block state read can ever force a chunk to load or pass through an unloaded gap. A
 * segment that leaves the loaded world is reported as a miss at the exact boundary.
 *
 * <p>Multipart entities ({@link PartEntity}, which also covers the dragon parts of vanilla, because they are NeoForge part
 * entities) are handled explicitly: {@link Level#getEntities(Entity, AABB, Predicate)} adds the parts of the loaded part
 * list, but a part entity itself is not part of the ordinary entity index of the level, so the part list is appended
 * separately and de-duplicated by identity. The actual hit part is never replaced by its root here: the native dragon
 * forwarding needs the exact part, and the caller is responsible for root-deduplicating its own bookkeeping through
 * {@link #root(Entity)}.
 */
public final class GunCollision {

    /**
     * Pick radius of every entity hit: the vanilla projectile margin, so a round does not slip through gaps that a vanilla
     * arrow would hit.
     */
    public static final double DEFAULT_INFLATION = 0.3D;

    private static final double EPSILON = 1.0E-4D;

    private GunCollision() {
    }

    /**
     * {@return the multipart root of an entity: the outermost {@link PartEntity} parent}.
     *
     * <p>Only the part hierarchy is resolved. A rider and its mount are deliberately <b>not</b> merged: they are two
     * separate living victims, and the owner exclusion applies the same-vehicle rule separately where it is wanted. The
     * recursion is bounded by identity, so a malformed hierarchy that points back to itself stops instead of looping.
     *
     * @param entity any entity, may be {@code null}
     */
    public static Entity root(@Nullable Entity entity) {
        if (entity == null) {
            return null;
        }
        Entity current = entity;
        //A part entity can only ever resolve upwards, and the chain is three deep in the worst native case; the bound keeps a
        //self referencing hierarchy from spinning forever
        for (int depth = 0; depth < 8 && current instanceof PartEntity<?> part; depth++) {
            Entity parent = part.getParent();
            if (parent == null || parent == current) {
                break;
            }
            current = parent;
        }
        return current;
    }

    /**
     * {@return the root identity of an entity, used to count a multipart target once per shot}.
     *
     * @param entity entity that may be a part or a plain entity
     */
    public static Entity rootIdentity(Entity entity) {
        Entity root = root(entity);
        return root == null ? entity : root;
    }

    /**
     * Traces the nearest block or entity collision on the segment from {@code from} to {@code to}.
     *
     * <p>The block part is a collider-only clip over the loaded part of the segment. The entity part scans the two blocks
     * around the segment and resolves every candidate against the exact segment, keeping the nearest intersection; the
     * shooter and its vehicles are excluded by the candidate filter as usual. A collision behind the first wall is never
     * returned, because the entity search is bounded by the block hit.
     *
     * @param level      level to search in
     * @param from       segment start, the position of the projectile after its previous movement
     * @param to         segment end, the position the projectile would like to reach this tick
     * @param owner      shooter whose own entities are never a target, may be {@code null}
     * @param inflation  pick margin added to every candidate box
     *
     * @return the nearest collision; a miss is located at {@code to} when the whole segment is loaded, otherwise at the real
     *         truncated endpoint where the segment reaches unloaded terrain
     */
    public static HitResult trace(Level level, Vec3 from, Vec3 to, @Nullable Entity owner, double inflation) {
        return trace(level, from, to, owner, inflation, null);
    }

    /**
     * Traces the nearest block or entity collision, optionally skipping entities for which a filter returns {@code false}.
     *
     * <p>The filter only removes candidate entities. It never changes the block hit, never widens the search and never moves
     * the end of the segment: an entity behind the nearest wall stays unreachable even when every entity in front of the wall
     * is filtered out.
     *
     * @param level     level to search in
     * @param from      segment start
     * @param to        segment end
     * @param owner     shooter whose own entities are never a target, may be {@code null}
     * @param inflation pick margin added to every candidate box
     * @param include   additional candidate filter, or {@code null} for no filter
     *
     * @return the nearest collision, or a miss at the authoritative (possibly truncated) end of the segment
     */
    public static HitResult trace(Level level, Vec3 from, Vec3 to, @Nullable Entity owner, double inflation,
          @Nullable Predicate<Entity> include) {
        BlockHitResult blockHit = clipBlocks(level, from, to);
        if (blockHit == null) {
            //The segment starts in unloaded terrain: there is no trustworthy collision at all
            return BlockHitResult.miss(from, Direction.UP, BlockPos.containing(from));
        }
        Vec3 end = blockHit.getLocation();
        EntityHitResult entityHit = clipEntities(level, from, end, owner, inflation, include);
        if (entityHit != null) {
            return entityHit;
        }
        return blockHit;
    }

    /**
     * Traces only the block collision of the loaded part of a segment.
     *
     * @param level level to clip in
     * @param from  segment start
     * @param to    segment end
     *
     * @return the block hit, or a miss at {@code to} when the whole segment is loaded, otherwise a miss at the boundary where
     *         the segment reaches unloaded terrain
     */
    public static HitResult traceBlocks(Level level, Vec3 from, Vec3 to) {
        BlockHitResult hit = clipBlocks(level, from, to);
        return hit == null ? BlockHitResult.miss(from, Direction.UP, BlockPos.containing(from)) : hit;
    }

    /**
     * {@return the nearest block collision of the loaded part of the segment, or {@code null} when the segment starts in
     *         unloaded terrain}.
     *
     * <p>The segment is walked one chunk at a time. Each step is clipped only up to a position just before the next chunk
     * boundary, then the next chunk is checked with {@link Level#hasChunk(int, int)} before it is entered. An unloaded chunk
     * therefore truncates the result at the real boundary. Native clipping also pads its endpoints, so every block, fluid
     * and shape-neighbor read uses a loaded-only view, including reads just outside an exact chunk boundary.
     *
     * @param level level to clip in
     * @param from  segment start
     * @param to    segment end
     */
    @Nullable
    private static BlockHitResult clipBlocks(Level level, Vec3 from, Vec3 to) {
        BlockGetter blocks = new LoadedBlockView(level);
        Vec3 cursor = from;
        Vec3 delta = to.subtract(from);
        double lengthSquared = delta.lengthSqr();
        if (lengthSquared < 1.0E-12D) {
            if (!isLoaded(level, cursor)) {
                return null;
            }
            return blocks.clip(new ClipContext(cursor, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                  CollisionContext.empty()));
        }
        Vec3 direction = delta.scale(1.0D / Math.sqrt(lengthSquared));
        //A tick is short and the range is bounded, but a malformed huge segment must not spin here either
        for (int guard = 0; guard < 512; guard++) {
            if (!isLoaded(level, cursor)) {
                return null;
            }
            Vec3 limit = chunkExit(cursor, to);
            if (limit == null) {
                //The segment ends inside the current chunk, which is loaded
                return blocks.clip(new ClipContext(cursor, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                      CollisionContext.empty()));
            }
            //Keep the geometric segment inside this chunk; the view also guards native traversal's endpoint padding.
            Vec3 inside = limit.subtract(direction.scale(EPSILON));
            BlockHitResult result;
            if (inside.distanceToSqr(cursor) <= 1.0E-12D) {
                result = BlockHitResult.miss(cursor, Direction.UP, BlockPos.containing(cursor));
            } else {
                result = blocks.clip(new ClipContext(cursor, inside, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                      CollisionContext.empty()));
            }
            if (result.getType() != HitResult.Type.MISS) {
                return result;
            }
            Vec3 next = limit.add(direction.scale(EPSILON));
            if (!isLoaded(level, next)) {
                //The next chunk is not loaded: the real truncated end of this sweep is the boundary, and nothing beyond it is
                //read, clipped or returned
                return BlockHitResult.miss(limit, Direction.UP, BlockPos.containing(cursor));
            }
            if (next.distanceToSqr(cursor) < 1.0E-9D) {
                return BlockHitResult.miss(cursor, Direction.UP, BlockPos.containing(cursor));
            }
            cursor = next;
        }
        return BlockHitResult.miss(cursor, Direction.UP, BlockPos.containing(cursor));
    }

    /** Native clipping and collision shapes can inspect adjacent positions; none of those reads may request a chunk. */
    private record LoadedBlockView(Level level) implements BlockGetter {
        @Nullable
        private LevelChunk chunk(BlockPos position) {
            return level.isOutsideBuildHeight(position) ? null
                  : level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
        }

        @Override
        public BlockState getBlockState(BlockPos position) {
            LevelChunk chunk = chunk(position);
            return chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(position);
        }

        @Override
        public FluidState getFluidState(BlockPos position) {
            LevelChunk chunk = chunk(position);
            return chunk == null ? Fluids.EMPTY.defaultFluidState() : chunk.getFluidState(position);
        }

        @Nullable
        @Override
        public BlockEntity getBlockEntity(BlockPos position) {
            LevelChunk chunk = chunk(position);
            return chunk == null ? null : chunk.getBlockEntity(position, LevelChunk.EntityCreationType.IMMEDIATE);
        }

        @Override
        public int getHeight() { return level.getHeight(); }

        @Override
        public int getMinBuildHeight() { return level.getMinBuildHeight(); }
    }

    /**
     * {@return whether the chunk that contains this position is fully loaded, without loading it}.
     *
     * @param level    level to query
     * @param position world position
     */
    public static boolean isLoaded(Level level, Vec3 position) {
        return level.hasChunk(Mth.floor(position.x) >> 4, Mth.floor(position.z) >> 4);
    }

    /**
     * {@return the position where the segment leaves the chunk of its start, or {@code null} when it ends inside it}.
     *
     * @param start loaded start position
     * @param to    segment end, potentially outside the chunk
     */
    @Nullable
    private static Vec3 chunkExit(Vec3 start, Vec3 to) {
        int chunkX = Mth.floor(start.x) >> 4;
        int chunkZ = Mth.floor(start.z) >> 4;
        double minX = chunkX << 4;
        double maxX = minX + 16.0D;
        double minZ = chunkZ << 4;
        double maxZ = minZ + 16.0D;
        double dx = to.x - start.x;
        double dz = to.z - start.z;
        double t = 1.0D;
        if (dx > 0.0D) {
            t = Math.min(t, (maxX - start.x) / dx);
        } else if (dx < 0.0D) {
            t = Math.min(t, (minX - start.x) / dx);
        }
        if (dz > 0.0D) {
            t = Math.min(t, (maxZ - start.z) / dz);
        } else if (dz < 0.0D) {
            t = Math.min(t, (minZ - start.z) / dz);
        }
        if (t >= 1.0D || t < 0.0D) {
            return null;
        }
        return start.add(dx * t, (to.y - start.y) * t, dz * t);
    }

    /**
     * {@return the nearest entity intersection of the segment, part entities included, or {@code null}}.
     *
     * @param level     level to search in
     * @param from      segment start
     * @param to        segment end
     * @param owner     shooter to exclude together with its vehicles, may be {@code null}
     * @param inflation pick margin of every candidate box
     */
    @Nullable
    public static EntityHitResult clipEntities(Level level, Vec3 from, Vec3 to, @Nullable Entity owner, double inflation) {
        return clipEntities(level, from, to, owner, inflation, null);
    }

    /**
     * {@return the nearest entity intersection of the segment, part entities included, or {@code null}}.
     *
     * <p>Candidates come from the native entity query of the search box and, additionally, from the NeoForge part entity
     * list of the level, because a part is not indexed as an ordinary entity. Every candidate is tested against the exact
     * segment.
     *
     * <p>Intersections are grouped by {@link #root(Entity)}. For a multipart root the nearest actually intersected part is
     * kept instead of the root box, so an oversized root hitbox cannot swallow a head or wing hit; only when no part of that
     * root really intersects the segment is the root itself used. A root and its parts are therefore reported at most once,
     * and the caller still receives the exact part entity so the native dragon forwarding stays intact.
     *
     * @param level     level to search in
     * @param from      segment start
     * @param to        segment end
     * @param owner     shooter to exclude together with its vehicles, may be {@code null}
     * @param inflation pick margin of every candidate box
     * @param include   additional candidate filter, or {@code null} for no filter
     */
    @Nullable
    public static EntityHitResult clipEntities(Level level, Vec3 from, Vec3 to, @Nullable Entity owner, double inflation,
          @Nullable Predicate<Entity> include) {
        AABB search = new AABB(from, to).inflate(Math.max(0.0D, inflation) + 1.0D);
        List<Entity> candidates = new ArrayList<>();
        Predicate<Entity> filter = candidate -> isCandidate(level, candidate, owner)
              && (include == null || include.test(candidate));
        for (Entity candidate : level.getEntities(owner, search, filter)) {
            candidates.add(candidate);
        }
        //Parts are not in the ordinary entity index of a level, so they have to be appended by hand. The identity check keeps a
        //level that does index them (or a PartEntity that is also returned by the query) from being counted twice.
        for (PartEntity<?> part : level.getPartEntities()) {
            if (part == owner || !filter.test(part)) {
                continue;
            }
            if (!part.getBoundingBox().intersects(search)) {
                continue;
            }
            boolean present = false;
            for (Entity candidate : candidates) {
                if (candidate == part) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                candidates.add(part);
            }
        }
        Map<Entity, BoxHit> partHits = new HashMap<>();
        Map<Entity, BoxHit> rootHits = new HashMap<>();
        for (Entity candidate : candidates) {
            double margin = Math.max(0.0D, inflation) + Math.max(0.0D, candidate.getPickRadius());
            Vec3 point = intersect(candidate, from, to, margin);
            if (point == null) {
                continue;
            }
            BoxHit hit = new BoxHit(candidate, point, from.distanceToSqr(point));
            Entity candidateRoot = root(candidate);
            Entity key = candidateRoot == null ? candidate : candidateRoot;
            if (candidate instanceof PartEntity<?>) {
                mergeNearest(partHits, key, hit);
            } else {
                mergeNearest(rootHits, key, hit);
            }
        }
        BoxHit nearest = null;
        Set<Entity> roots = new HashSet<>(partHits.keySet());
        roots.addAll(rootHits.keySet());
        for (Entity key : roots) {
            //A real part intersection always wins over the root box of the same multipart entity; a root without an
            //intersected part is the fallback for generic multipart entities and for plain living entities
            BoxHit chosen = partHits.get(key);
            if (chosen == null) {
                chosen = rootHits.get(key);
            }
            if (chosen == null) {
                continue;
            }
            if (nearest == null || chosen.distance < nearest.distance
                  || (chosen.distance == nearest.distance && chosen.entity.getId() < nearest.entity.getId())) {
                nearest = chosen;
            }
        }
        return nearest == null ? null : new EntityHitResult(nearest.entity, nearest.point);
    }

    /**
     * Keeps the nearest hit of one multipart root, with the lower entity id as deterministic tie break.
     */
    private static void mergeNearest(Map<Entity, BoxHit> hits, Entity key, BoxHit candidate) {
        BoxHit previous = hits.get(key);
        if (previous == null || candidate.distance < previous.distance
              || (candidate.distance == previous.distance && candidate.entity.getId() < previous.entity.getId())) {
            hits.put(key, candidate);
        }
    }

    /**
     * {@return the first intersection point of the segment with the box of an entity, or {@code null} when it misses}.
     *
     * <p>A segment that starts inside the box reports its own start. Clipping a segment that starts inside a box would
     * report a miss, which would let a shot fired from inside a hitbox pass through that entity.
     *
     * @param entity entity whose current box is tested
     * @param from   segment start
     * @param to     segment end
     * @param margin box margin
     */
    @Nullable
    public static Vec3 intersect(Entity entity, Vec3 from, Vec3 to, double margin) {
        Vec3 point;
        try {
            AABB box = entity.getBoundingBox().inflate(margin);
            if (box.contains(from)) {
                return from;
            }
            point = box.clip(from, to).orElse(null);
        } catch (IllegalArgumentException brokenBox) {
            //An infinite or NaN hitbox cannot be clipped by vanilla geometry; such an entity is simply not collidable
            return null;
        }
        return point;
    }

    /**
     * {@return whether an entity may be a collision candidate of a shot}.
     *
     * <p>Spectators, removed and dead entities and anything that is not alive are never hit; the shooter, everything riding
     * the same root vehicle as the shooter and the shooter's own parts are skipped so a round can not collide with its
     * origin. Everything else is left to the native {@code canBeHitByProjectile} of the entity and to the shooter's
     * {@code canHitEntity} rule that the projectile applies on top. A multipart root and its parts are independent
     * candidates here; which one is finally reported is decided by {@link #clipEntities}.
     *
     * @param level level of the shot
     * @param candidate candidate entity
     * @param owner shooter, may be {@code null}
     */
    private static boolean isCandidate(Level level, Entity candidate, @Nullable Entity owner) {
        if (candidate == null || candidate == owner || candidate.isSpectator()) {
            return false;
        }
        if (!candidate.isAlive() || candidate.isRemoved()) {
            return false;
        }
        Entity candidateRoot = root(candidate);
        if (owner != null && candidateRoot != null) {
            if (candidateRoot == owner || candidateRoot == root(owner)) {
                return false;
            }
            if (owner.isPassengerOfSameVehicle(candidateRoot)) {
                return false;
            }
        }
        return candidate.canBeHitByProjectile();
    }

    /**
     * One resolved box intersection of one candidate.
     */
    private static final class BoxHit {

        private final Entity entity;
        private final Vec3 point;
        private final double distance;

        private BoxHit(Entity entity, Vec3 point, double distance) {
            this.entity = entity;
            this.point = point;
            this.distance = distance;
        }
    }

    /**
     * {@return whether the block at this position has a colliding shape}, used by callers that need to know whether a shot
     * stopped on terrain.
     *
     * @param level    level to query
     * @param position block position
     */
    public static boolean isCollidingBlock(BlockGetter level, BlockPos position) {
        return !level.getBlockState(position).getCollisionShape(level, position).isEmpty();
    }
}
