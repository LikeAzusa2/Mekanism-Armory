package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Server-side entry point of every Omega ability: the Vector Fold teleport, the Tactical Analysis scan, the Resonant Feed
 * transfer and the Fire Control aim/recoil assist.
 *
 * <h2>Public testable entry points</h2>
 * {@link #tick(ServerPlayer)}, {@link #fold(ServerPlayer)}, {@link #feed(ServerPlayer)} and {@link #scan(ServerPlayer)} are
 * stable, side-effect-scoped methods a GameTest can call directly. {@link #beforeShot(ServerPlayer, ItemStack)} and
 * {@link #afterSuccessfulShot(ServerPlayer, ItemStack)} are the exact hooks the parent inserts into the rifle and sniper
 * shot pipelines.
 *
 * <h2>Automatic driving</h2>
 * The class is a game-bus subscriber: it drives the scan and the feed of every server player once per tick and drops the
 * per-player state on logout, dimension change, death and server stop. It never forces chunk loading and never touches the
 * client.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class OmegaAbilities {

    private OmegaAbilities() {
    }

    // ------------------------------------------------------------------ public testable entry points

    /**
     * Runs one server tick of the passive abilities (scan and feed) for this player.
     *
     * @param player ticking player
     */
    public static void tick(ServerPlayer player) {
        if (player == null || player.level().isClientSide()) {
            return;
        }
        TacticalScanAbility.scan(player);
        ResonantFeedAbility.feed(player);
    }

    /**
     * Attempts one Vector Fold teleport and returns whether a real teleport happened.
     *
     * @param player folding player
     *
     * @return {@code true} if the player really teleported (and paid)
     */
    public static boolean fold(ServerPlayer player) {
        return VectorFoldAbility.fold(player);
    }

    /**
     * Runs one tick of the Resonant Feed and returns the total energy really moved into the hands.
     *
     * @param player feeding player
     *
     * @return the energy transferred this tick, in Joules
     */
    public static long feed(ServerPlayer player) {
        return ResonantFeedAbility.feed(player);
    }

    /**
     * Runs one Tactical Analysis scan (subject to the 5-tick interval) and returns the current targets.
     *
     * @param player scanning player
     *
     * @return the current scan targets, nearest first
     */
    public static List<OmegaAbilityTarget> scan(ServerPlayer player) {
        return TacticalScanAbility.scan(player);
    }

    /**
     * Opens a paid, bounded aim correction scope for one shot.
     *
     * <p>The parent must call this only after the shot's resources were validated and immediately before the projectile is
     * configured or the beam direction is sampled, and must close the returned scope on every branch.
     *
     * @param player shooting player
     * @param weapon the exact main-hand weapon stack
     *
     * @return the shot scope (never {@code null})
     */
    public static FireControlAbility.ShotScope beforeShot(ServerPlayer player, ItemStack weapon) {
        return FireControlAbility.beforeShot(player, weapon);
    }

    /**
     * Marks the matching active shot scope as committed and pays the recoil after a successful shot.
     *
     * @param player shooting player
     * @param weapon the exact main-hand weapon stack
     */
    public static void afterSuccessfulShot(ServerPlayer player, ItemStack weapon) {
        FireControlAbility.afterSuccessfulShot(player, weapon);
    }

    public static void afterSuccessfulShot(ServerPlayer player, ItemStack weapon, java.util.UUID shot) {
        FireControlAbility.afterSuccessfulShot(player, weapon, shot);
    }

    /**
     * {@return the last successful scan targets of this player, nearest first, or an empty list}
     *
     * @param player scanning player
     */
    public static List<OmegaAbilityTarget> scanTargets(ServerPlayer player) {
        return TacticalScanAbility.targets(player);
    }

    // ------------------------------------------------------------------ automatic driving and cleanup

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            tick(player);
        }
    }

    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            forget(player);
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            forget(player);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            forget(player);
        }
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            forget(player);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        //Per-player maps are weak; nothing global to clear beyond letting them be collected.
    }

    private static void forget(@Nullable ServerPlayer player) {
        if (player == null) {
            return;
        }
        TacticalScanAbility.clear(player);
    }
}
