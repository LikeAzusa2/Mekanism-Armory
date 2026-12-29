package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.common.combat.GravitationalConfinementCombat;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorInterop;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import mekanism.api.energy.IEnergyContainer;
import mekanism.api.event.MekanismTeleportEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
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
 * Sample the server's look direction from far to near and check nearby floor heights at each sample.
 * Intervening walls are allowed. The full three-dimensional movement must remain within the selected range.
 *
 * <h2>Landing tests</h2>
 * A candidate is legal only when:
 * <ul>
 *     <li>every coordinate is finite;</li>
 *     <li>every chunk under the full player bounding box is already loaded (never force-load);</li>
 *     <li>the whole player box lies inside the world border and inside the world's build height;</li>
 *     <li>the whole player box is collision-free, including other entities;</li>
 *     <li>without gravity control, no lava, fire, or other hazardous block/fluid intersects the box or the block supporting it;</li>
 *     <li>without gravity control, the destination is safely supported (a solid floor directly below), so the player cannot fall into the void.</li>
 * </ul>
 *
 * <h2>Cost and cooldown</h2>
 * The price is {@code ceil(1_000_000 * actualMovedDistance)} Joules, charged only after a real teleport, from the boots'
 * native energy container. A refused event, an illegal endpoint or a failed teleport charges nothing and applies no
 * cooldown. The 4-tick player cooldown is kept in the global overworld game clock, so switching boots does not reset it.
 */
public final class VectorFoldAbility {

    /** Energy price per block actually moved, in Joules. */
    public static final long ENERGY_PER_BLOCK = 1_000_000L;
    /** Player cooldown after a real teleport, in ticks. */
    public static final int COOLDOWN_TICKS = 4;
    /** Minimum moved distance that still counts as a real teleport, in blocks. */
    private static final double MIN_MOVE = 1.0E-3D;
    /** Number of fallback samples walked back from the range limit toward the player. */
    private static final int FALLBACK_STEPS = 16;
    private static final int VERTICAL_SEARCH = 3;

    private static final Map<ServerPlayer, Long> READY_AT = new WeakHashMap<>();
    // Teleport listeners may try to fold the same player while the first event is still being posted.
    private static final Set<ServerPlayer> FOLDING = Collections.newSetFromMap(new IdentityHashMap<>());

    private VectorFoldAbility() {
    }

    /**
     * {@return the configured fold range in blocks, or {@code 0} when the boots' unit is missing or disabled}
     *
     * @param player folding player
     */
    public static int range(ServerPlayer player) {
        return range((Player) player);
    }

    public static int range(Player player) {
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
        if (dev.likeazusa2.mekanismarmory.common.horizon.HorizonTransit.pulling(player)) return false;
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        if (!playable(player) || cooldownRemaining(player) > 0 || !FOLDING.add(player)) return false;
        try {
            return attemptFold(player, level);
        } finally {
            FOLDING.remove(player);
        }
    }

    private static boolean attemptFold(ServerPlayer player, ServerLevel level) {
        if (GravitationalConfinementCombat.isConfinementLockActive(player)) return false;
        int range = range(player);
        if (range <= 0) {
            return false;
        }
        Endpoint endpoint = findEndpoint(player, range);
        if (endpoint == null) {
            return false;
        }
        //The native teleport event may veto the teleport; a veto costs nothing.
        Vec3 direction = player.getViewVector(1.0F);
        Direction facing = Direction.getNearest(direction.x, direction.y, direction.z);
        BlockHitResult target = new BlockHitResult(endpoint.position(), facing, endpoint.block(), false);
        ItemStack boots = player.getItemBySlot(EquipmentSlot.FEET);
        Vec3 from = player.position();
        MekanismTeleportEvent.MekaTool event = new MekanismTeleportEvent.MekaTool(player, endpoint.position().x,
              endpoint.position().y, endpoint.position().z, boots, target);
        if (NeoForge.EVENT_BUS.post(event).isCanceled()) return false;
        // Event listeners may change the world, move the player, switch equipment or revoke the ability.
        if (player.level() != level || !playable(player) || !from.equals(player.position())
              || boots != player.getItemBySlot(EquipmentSlot.FEET)
              || GravitationalConfinementCombat.isConfinementLockActive(player)) {
            return false;
        }
        double moved = from.distanceTo(endpoint.position());
        if (moved < MIN_MOVE || moved > range(player)
              || endpoint.free() != freeFold(player)
              || !validSpace(level, player, endpoint.position(), endpoint.free())) return false;
        if (!endpoint.free() && (!level.hasChunkAt(endpoint.block())
              || surface(level, endpoint.block()) != endpoint.position().y)) return false;
        long cost = ceilCost(moved);
        IEnergyContainer payer = OmegaEnergy.energy(boots);
        if (cost <= 0L || payer == null || !OmegaEnergy.pay(player, EquipmentSlot.FEET, cost, false)) return false;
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
            OmegaEnergy.refund(payer, cost);
            return false;
        }
        long actualCost = ceilCost(actual);
        if (actualCost < cost) {
            OmegaEnergy.refund(payer, cost - actualCost);
        }
        READY_AT.put(player, now(player) + COOLDOWN_TICKS);
        dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(player, "ch5_fold");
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

    public static boolean freeFold(Player player) {
        return OmegaArmorInterop.hasGravityControl(player.getItemBySlot(EquipmentSlot.CHEST));
    }

    /** Shared, read-only prediction. The server repeats this search from its own view on every intent. */
    @Nullable
    public static Endpoint findEndpoint(Player player, int range) {
        if (range <= 0 || range > 16) return null;
        Vec3 from = player.position();
        Vec3 look = player.getViewVector(1.0F);
        if (!finite(from) || !finite(look) || look.lengthSqr() < 1.0E-9D) return null;
        Level level = player.level();
        Vec3 ray = look.normalize().scale(range);
        if (freeFold(player)) {
            // No floor snapping. If the endpoint is solid, back off along the same ray.
            for (int step = FALLBACK_STEPS; step > 0; --step) {
                Vec3 feet = from.add(ray.scale((double) step / FALLBACK_STEPS));
                // A rounded coordinate at the world edge can exceed the range by a few nanometres.
                if (from.distanceToSqr(feet) > range * range) {
                    feet = from.add(feet.subtract(from).scale(1 - 1e-8));
                }
                if (validSpace(level, player, feet, true)) return new Endpoint(feet, BlockPos.containing(feet), true);
            }
            return null;
        }
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        long previous = Long.MIN_VALUE;
        // Sample from far to near. Quantize only the search cell, never the actual collision surface.
        for (int step = FALLBACK_STEPS; step > 0; --step) {
            double fraction = (double) step / FALLBACK_STEPS;
            int x = Mth.floor(from.x + ray.x * fraction);
            int z = Mth.floor(from.z + ray.z * fraction);
            double aimY = from.y + ray.y * fraction;
            int base = Mth.floor(aimY + 0.5D) - 1;
            long cell = BlockPos.asLong(x, base, z);
            if (cell == previous) continue;
            previous = cell;
            double horizontal = from.distanceToSqr(x + 0.5D, from.y, z + 0.5D);
            if (horizontal > range * range || !level.hasChunk(x >> 4, z >> 4)) continue;
            // Probe at most seven supports per cell, starting at the expected floor. Most flat paths end on probe one.
            int sign = aimY < base + 1 ? -1 : 1;
            for (int i = 0; i <= VERTICAL_SEARCH * 2; ++i) {
                int offset = (i % 2 == 0 ? -i / 2 : (i + 1) / 2) * sign;
                cursor.set(x, base + offset, z);
                double top = surface(level, cursor);
                if (!Double.isFinite(top)) continue;
                double dy = top - from.y;
                if (horizontal + dy * dy > range * range) continue;
                if (x == player.getBlockX() && z == player.getBlockZ() && Math.abs(dy) < MIN_MOVE) continue;
                Vec3 feet = new Vec3(x + 0.5D, top, z + 0.5D);
                if (validSpace(level, player, feet, false)) return new Endpoint(feet, cursor.immutable(), false);
            }
        }
        return null;
    }

    /** Read the actual centre of the shape, including partial blocks such as slabs and paths. */
    private static double surface(Level level, BlockPos support) {
        if (level.isOutsideBuildHeight(support)) return Double.NaN;
        BlockState state = level.getBlockState(support);
        if (state.isAir() || isHazard(state, state.getFluidState())) return Double.NaN;
        var shape = state.getCollisionShape(level, support);
        return shape.isEmpty() ? Double.NaN : support.getY() + shape.max(Direction.Axis.Y, 0.5D, 0.5D);
    }

    private static boolean validSpace(Level level, Player player, Vec3 feet, boolean free) {
        AABB box = player.getDimensions(player.getPose()).makeBoundingBox(feet);
        return finite(box) && box.minY >= level.getMinBuildHeight() && box.maxY <= level.getMaxBuildHeight()
              && level.getWorldBorder().isWithinBounds(box) && chunksLoaded(level, box)
              && level.noCollision(player, box) && (free || !hazardIntersects(level, box));
    }

    private static boolean chunksLoaded(Level level, AABB box) {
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

    private static boolean hazardIntersects(Level level, AABB box) {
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
                    BlockState state = level.getBlockState(cursor);
                    if (isHazard(state, state.getFluidState())) {
                        return true;
                    }
                }
            }
        }
        return false;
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
              || state.is(net.minecraft.world.level.block.Blocks.CACTUS)
              || state.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)
              || state.is(net.minecraft.world.level.block.Blocks.WITHER_ROSE)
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

    /** The teleport event references the floor, or the destination cell for a free fold. */
    public record Endpoint(Vec3 position, BlockPos block, boolean free) {
    }
}
