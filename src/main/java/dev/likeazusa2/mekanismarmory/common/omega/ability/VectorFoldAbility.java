package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.Map;
import java.util.WeakHashMap;
import mekanism.api.event.MekanismTeleportEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import org.jetbrains.annotations.Nullable;

/**
 * Vector Fold: an authoritative short cross-wall teleport of the wearer of the Omega boots.
 *
 * <h2>Endpoint</h2>
 * The endpoint is derived on the server from the player's own look vector, never from a client coordinate. A ray of the
 * configured {@code fold_range} blocks is cast from the eye; the first legal landing point along that ray (walking from the
 * far end back toward the player) is used, so a wall in front of the player is crossed and the nearest legal point before
 * the range limit is chosen instead of failing outright. Cross-wall travel is explicitly allowed: the ray is only a
 * direction guide, the destination itself is validated by the full landing tests below.
 *
 * <h2>Landing tests</h2>
 * A candidate is legal only when:
 * <ul>
 *     <li>every coordinate is finite;</li>
 *     <li>every chunk under the full player bounding box is already loaded (never force-load);</li>
 *     <li>the whole player box lies inside the world border and inside the world's build height;</li>
 *     <li>the whole player box is collision-free, including other entities;</li>
 *     <li>no lava, fire, or other hazardous block/fluid intersects the box or the block supporting it;</li>
 *     <li>the destination is safely supported (a solid floor directly below), so the player cannot fall into the void.</li>
 * </ul>
 *
 * <h2>Cost and cooldown</h2>
 * The price is {@code ceil(1_000_000 * actualMovedDistance)} Joules, charged only after a real teleport, from the boots'
 * native energy container. A refused event, an illegal endpoint or a failed teleport charges nothing and applies no
 * cooldown. The 40-tick player cooldown is kept in the global overworld game clock, so switching boots does not reset it.
 */
public final class VectorFoldAbility {

    /** Energy price per block actually moved, in Joules. */
    public static final long ENERGY_PER_BLOCK = 1_000_000L;
    /** Player cooldown after a real teleport, in ticks. */
    public static final int COOLDOWN_TICKS = 40;
    /** Minimum moved distance that still counts as a real teleport, in blocks. */
    private static final double MIN_MOVE = 1.0E-3D;
    /** Number of fallback samples walked back from the range limit toward the player. */
    private static final int FALLBACK_STEPS = 16;

    private static final Map<ServerPlayer, Long> READY_AT = new WeakHashMap<>();

    private VectorFoldAbility() {
    }

    /**
     * {@return the configured fold range in blocks, or {@code 0} when the boots' unit is missing or disabled}
     *
     * @param player folding player
     */
    public static int range(ServerPlayer player) {
        return (int) Math.round(ArmoryOmegaModules.number(player, Kind.VECTOR_FOLD, "fold_range"));
    }

    /**
     * {@return the remaining cooldown in ticks, or {@code 0} when the fold is ready}
     *
     * @param player folding player
     */
    public static int cooldownRemaining(ServerPlayer player) {
        Long ready = READY_AT.get(player);
        if (ready == null) {
            return 0;
        }
        long now = now(player);
        return (int) Math.max(0, ready - now);
    }

    /**
     * Attempts one fold of this player and returns whether a real teleport happened.
     *
     * <p>All validation happens before any mutation. The native teleport event is fired after the endpoint is proven legal
     * and before the teleport; a cancelled event, an illegal endpoint, or a failed teleport leaves the player, the energy
     * and the cooldown untouched.
     *
     * @param player folding player
     *
     * @return {@code true} if the player really teleported (and paid)
     */
    public static boolean fold(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        if (!playable(player)) {
            return false;
        }
        if (cooldownRemaining(player) > 0) {
            return false;
        }
        int range = range(player);
        if (range <= 0) {
            return false;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0F);
        if (!finite(eye) || !finite(look) || look.lengthSqr() < 1.0E-9D) {
            return false;
        }
        Vec3 direction = look.normalize();
        Endpoint endpoint = findEndpoint(level, player, eye, direction, range);
        if (endpoint == null) {
            return false;
        }
        //The native teleport event may veto the teleport; a veto costs nothing.
        net.minecraft.core.Direction facing = net.minecraft.core.Direction.getNearest(direction.x, direction.y, direction.z);
        BlockHitResult target = new BlockHitResult(endpoint.position(), facing, endpoint.support(), false);
        MekanismTeleportEvent.MekaTool event = new MekanismTeleportEvent.MekaTool(player, endpoint.position().x,
              endpoint.position().y, endpoint.position().z, player.getItemBySlot(EquipmentSlot.FEET), target);
        if (NeoForge.EVENT_BUS.post(event).isCanceled()) {
            return false;
        }
        if (range(player) <= 0 || endpoint.position().distanceTo(player.position()) > range(player)
              || validate(level, player, endpoint.position()) == null) {
            return false;
        }
        double moved = player.position().distanceTo(endpoint.position());
        long cost = ceilCost(moved);
        if (cost <= 0L) {
            return false;
        }
        if (!OmegaEnergyBridge.payFeet(player, cost)) {
            return false;
        }
        Vec3 from = player.position();
        try {
            if (player.isPassenger()) {
                player.dismountTo(endpoint.position().x, endpoint.position().y, endpoint.position().z);
            } else {
                player.teleportTo(endpoint.position().x, endpoint.position().y, endpoint.position().z);
            }
            player.resetFallDistance();
        } catch (RuntimeException exception) {
            //The native move may have completed before a later notification failed. Settle the actual movement below.
            com.mojang.logging.LogUtils.getLogger().warn("Omega fold notification failed after teleport attempt", exception);
        }
        double actual = player.position().distanceTo(from);
        if (actual < MIN_MOVE) {
            //The teleport was refused by the level (no movement): refund the exact amount and apply no cooldown.
            OmegaEnergyBridge.refundFeet(player, cost);
            return false;
        }
        long actualCost = ceilCost(actual);
        if (actualCost < cost) {
            OmegaEnergyBridge.refundFeet(player, cost - actualCost);
        }
        READY_AT.put(player, now(player) + COOLDOWN_TICKS);
        ArmorySounds.at(level, from, ArmorySounds.OMEGA_FOLD_OUT, .45F);
        ArmorySounds.play(player, ArmorySounds.OMEGA_FOLD_IN, .56F);
        return true;
    }

    /**
     * {@return the price of moving {@code distance} blocks, rounded up to whole Joules, or {@code 0} for a non-finite or
     * non-positive distance}
     *
     * @param distance moved distance in blocks
     */
    public static long ceilCost(double distance) {
        if (!Double.isFinite(distance) || distance <= 0.0D) {
            return 0L;
        }
        return (long) Math.ceil(ENERGY_PER_BLOCK * distance);
    }

    /**
     * Walks the look ray from the range limit back toward the player and returns the first legal landing point.
     */
    @Nullable
    private static Endpoint findEndpoint(ServerLevel level, ServerPlayer player, Vec3 eye, Vec3 direction, int range) {
        //Clip the ray so a wall does not hide the legal point behind it: cross-wall is allowed, so the ray is only a guide
        //for the distance, and every sample is validated on its own.
        for (int step = 0; step <= FALLBACK_STEPS; step++) {
            double fraction = 1.0D - (double) step / FALLBACK_STEPS;
            double distance = range * fraction;
            Vec3 feet = eye.add(direction.scale(distance)).subtract(0, player.getEyeHeight(), 0);
            Endpoint endpoint = validate(level, player, feet);
            if (endpoint != null && endpoint.position().distanceTo(player.position()) <= range) {
                return endpoint;
            }
        }
        return null;
    }

    /**
     * Validates one candidate feet position and returns the snapped endpoint, or {@code null} when it is illegal.
     */
    @Nullable
    private static Endpoint validate(ServerLevel level, ServerPlayer player, Vec3 feet) {
        if (!finite(feet)) {
            return null;
        }
        Vec3 snapped = new Vec3(Math.floor(feet.x) + 0.5D, feet.y, Math.floor(feet.z) + 0.5D);
        AABB box = player.getDimensions(player.getPose()).makeBoundingBox(snapped);
        if (!finite(box)) {
            return null;
        }
        //World border and build height: the whole box must be inside.
        if (!level.getWorldBorder().isWithinBounds(box)) {
            return null;
        }
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight();
        if (box.minY < minY || box.maxY > maxY) {
            return null;
        }
        //Every chunk under the full player box must already be loaded; never force-load.
        if (!chunksLoaded(level, box)) {
            return null;
        }
        //Collision-free, including other entities.
        if (!level.noCollision(player, box)) {
            return null;
        }
        //No lava/fire/void/hazard intersecting the box or its support.
        if (hazardIntersects(level, box)) {
            return null;
        }
        //Safe support: a solid floor directly below the box, so the player cannot fall into the void.
        BlockPos support = BlockPos.containing(snapped.x, box.minY - 0.05D, snapped.z);
        if (!isSafeSupport(level, support)) {
            return null;
        }
        return new Endpoint(snapped, support);
    }

    private static boolean chunksLoaded(ServerLevel level, AABB box) {
        int minChunkX = ((int) Math.floor(box.minX)) >> 4;
        int maxChunkX = ((int) Math.floor(box.maxX)) >> 4;
        int minChunkZ = ((int) Math.floor(box.minZ)) >> 4;
        int maxChunkZ = ((int) Math.floor(box.maxZ)) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                if (!level.hasChunk(chunkX, chunkZ)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean hazardIntersects(ServerLevel level, AABB box) {
        int minX = (int) Math.floor(box.minX);
        int maxX = (int) Math.floor(box.maxX);
        int minY = (int) Math.floor(box.minY);
        int maxY = (int) Math.floor(box.maxY);
        int minZ = (int) Math.floor(box.minZ);
        int maxZ = (int) Math.floor(box.maxZ);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);
                    if (isHazard(level.getBlockState(cursor), level.getFluidState(cursor))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isSafeSupport(ServerLevel level, BlockPos support) {
        if (support.getY() < level.getMinBuildHeight()) {
            return false;
        }
        BlockState state = level.getBlockState(support);
        FluidState fluid = level.getFluidState(support);
        if (isHazard(state, fluid)) {
            return false;
        }
        //The support must be a real solid surface the player can stand on, not air/void.
        return !state.getCollisionShape(level, support).isEmpty();
    }

    private static boolean isHazard(BlockState state, FluidState fluid) {
        if (!fluid.isEmpty() && (fluid.is(Fluids.LAVA) || fluid.is(Fluids.FLOWING_LAVA))) {
            return true;
        }
        if (state.isAir()) {
            return false;
        }
        //Fire, magma, campfire, soul fire and any block that damages on contact are hazardous landing surfaces.
        return state.getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock
              || state.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
              || state.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
              || state.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE)
              || state.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE)
              || state.is(net.minecraft.world.level.block.Blocks.FIRE)
              || state.is(net.minecraft.world.level.block.Blocks.LAVA)
              || state.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW);
    }

    private static boolean playable(ServerPlayer player) {
        return player.isAlive() && !player.isDeadOrDying() && !player.isRemoved() && player.isAddedToLevel()
              && !player.isSpectator() && player.containerMenu == player.inventoryMenu;
    }

    private static long now(ServerPlayer player) {
        return player.serverLevel().getServer().overworld().getGameTime();
    }

    private static boolean finite(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    private static boolean finite(AABB box) {
        return Double.isFinite(box.minX) && Double.isFinite(box.minY) && Double.isFinite(box.minZ)
              && Double.isFinite(box.maxX) && Double.isFinite(box.maxY) && Double.isFinite(box.maxZ);
    }

    /** A validated landing point and the block that supports it. */
    private record Endpoint(Vec3 position, BlockPos support) {
    }

    /**
     * Thin indirection over the shared {@link dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy} API so the fold never touches a
     * fictional battery: payment and refund go through the boots' real native energy container.
     */
    private static final class OmegaEnergyBridge {

        private static boolean payFeet(ServerPlayer player, long cost) {
            return dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy.pay(player, EquipmentSlot.FEET, cost, false);
        }

        private static void refundFeet(ServerPlayer player, long amount) {
            if (amount <= 0L) {
                return;
            }
            mekanism.api.energy.IEnergyContainer container =
                  mekanism.common.util.StorageUtils.getEnergyContainer(player.getItemBySlot(EquipmentSlot.FEET), 0);
            if (container == null) {
                return;
            }
            long stored = container.getEnergy();
            long room = Math.max(0L, container.getMaxEnergy() - stored);
            container.setEnergy(stored + Math.min(amount, room));
        }
    }
}
