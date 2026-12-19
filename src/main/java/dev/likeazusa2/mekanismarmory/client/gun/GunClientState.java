package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload;
import dev.likeazusa2.mekanismarmory.common.network.GunShotPayload;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Authoritative-derived client state of the Meka-Rifle: accepted-shot recoil, per-shooter reload progress and the latest
 * authoritative failure.
 *
 * <p>Nothing here predicts a shot, a hit or a resource change; every value is fed from a server payload that was already
 * validated and committed server-side. Animation state is kept <em>per shooter UUID</em>, so the local player's own HUD
 * and first-person animation read the local entry while every third-person observer animates exactly the shooter being
 * rendered and never borrows the local player's recoil or reload.
 *
 * <p>A payload is accepted only when its {@code shooterId} resolves in the current client level to an entity whose UUID
 * equals the payload UUID. That single check binds every stored entry to the current world and to a real shooter, so a
 * stale, replayed or forged identifier cannot animate an unrelated entity.
 *
 * <p>Reload progress is interpolated from the authoritative {@code remainingTicks} at receipt time, because the server may
 * send only the start and the end of a reload. A local countdown reaching zero only ends the visual progress; it never
 * invents a completed reload, which is only ever accepted from the server. A failure-only payload updates the HUD message
 * and never touches the reload state.
 *
 * <p>The state map is bounded and pruned every client tick; it is dropped on world change, disconnect and login.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class GunClientState {

    /** Ticks a failure message stays on the HUD. */
    private static final int FAILURE_LIFETIME_TICKS = 60;
    /** Ticks the recoil impulse decays over. */
    private static final int RECOIL_TICKS = 6;
    /** Milliseconds at 20 ticks per second, the interpolation base of both effects. */
    private static final double MILLIS_PER_TICK = 50.0D;
    /** Hard bound on tracked shooters; the last touched entries are kept. */
    private static final int MAX_TRACKED = 128;
    /** Milliseconds after which a finished entry without recoil is pruned. */
    private static final long IDLE_LIFETIME_MILLIS = 5_000L;
    /** Ticks of grace after the interpolated countdown before an unheard-of reload entry is pruned. */
    private static final double RELOAD_STALE_TICKS = 100D;

    private static ClientLevel world;

    private static final Map<UUID, ShooterState> SHOOTERS = new HashMap<>();

    @Nullable
    private static String failureKey;
    private static long failureStamp;
    private static int hudSlot = -1;
    private static Item hudItem;
    private static ItemStack hudStack = ItemStack.EMPTY;
    private static GunMode hudMode;
    private static boolean hudReloadValid;

    private GunClientState() {
    }

    /** Authoritative animation state of one shooter. */
    private static final class ShooterState {
        private int entityId = -1;
        private long recoilStamp = Long.MIN_VALUE;
        private float recoilImpulse;
        private boolean reloading;
        private long reloadStamp = Long.MIN_VALUE;
        private int remainingAtReceipt;
        private int total;
        private LoadingKind kind = LoadingKind.NONE;
        private int plannedRounds;
        private int replacementCapacity;
        private GunMode mode = GunMode.LASER;
        private long lastTouch = Long.MIN_VALUE;
    }

    // ------------------------------------------------------------------ payload entry points (from GunNetwork)

    /**
     * Applies one accepted-shot payload: spawns the world beam/tracer and raises the recoil impulse of the exact shooter.
     * A payload whose shooter id does not resolve to the payload UUID still draws its already-validated world segment but
     * never alters animation state. Never throws.
     *
     * @param payload accepted-shot payload
     */
    public static void onShot(GunShotPayload payload) {
        if (payload == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            return;
        }
        syncWorld(level);
        if (!RifleShotEffects.onShot(payload)) {
            return;
        }
        if (payload.mode().isBeam() || !shooterMatches(level, payload.shooterId(), payload.shooterUuid())) {
            return;
        }
        dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects.rifleShot(payload.shooterUuid(), payload.mode());
        //Exactly one firing sound per accepted receipt, at the shooter's real position; a payload that does not resolve to a
        //real shooter in this world never reaches here, so a stale/forged shot is silent.
        GunSounds.playFire(level, payload.mode(), payload.fromX(), payload.fromY(), payload.fromZ());
        long now = Util.getMillis();
        ShooterState state = state(payload.shooterUuid());
        state.entityId = payload.shooterId();
        // Accumulate rapid accepted shots while keeping every existing pose query in its original 0..1 range.
        double age = elapsedTicks(state.recoilStamp);
        float residual = (float) (state.recoilImpulse * Math.max(0, 1 - age / RECOIL_TICKS));
        float paidScale = dev.likeazusa2.mekanismarmory.client.omega.input.OmegaAbilityClientState.consumeRecoilScale(
              dev.likeazusa2.mekanismarmory.common.network.OmegaAbilityFeedbackPayload.rifleShot(payload.shotId()));
        state.recoilImpulse = Math.min(1.65F, residual + paidScale);
        state.recoilStamp = now;
        state.lastTouch = now;
        prune();
    }

    /**
     * Applies one client-bound reload payload. A payload carrying an authoritative failure only updates the HUD message of
     * the local player and never resets, restarts or advances the reload state, so a failed reload attempt cannot fake a
     * completed one. Any other payload is a reload-state message and is stored for its exact shooter.
     *
     * @param payload reload payload
     */
    public static void onReload(GunReloadPayload payload) {
        if (payload == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            return;
        }
        syncWorld(level);
        if (!shooterMatches(level, payload.shooterId(), payload.shooterUuid())) {
            return;
        }
        observeHudContext();
        long now = Util.getMillis();
        if (payload.hasFailure()) {
            LocalPlayer local = minecraft.player;
            if (local != null && local.getUUID().equals(payload.shooterUuid()) && hudItem instanceof MekaRifleItem) {
                failureKey = payload.failureKey();
                failureStamp = now;
            }
            return;
        }
        ShooterState state = state(payload.shooterUuid());
        state.entityId = payload.shooterId();
        state.lastTouch = now;
        LocalPlayer local = minecraft.player;
        if (local != null && local.getUUID().equals(payload.shooterUuid())) {
            hudReloadValid = payload.reloading() && hudItem instanceof MekaRifleItem && payload.mode() == hudMode;
        }
        if (payload.reloading()) {
            state.kind = payload.kind();
            state.plannedRounds = payload.plannedRounds();
            state.replacementCapacity = payload.replacementCapacity();
            state.mode = payload.mode();
            int remaining = payload.remainingTicks();
            boolean wasReloading = state.reloading;
            if (!wasReloading) {
                //A new authoritative reload: its receipt value is the whole countdown.
                state.total = Math.max(payload.totalTicks(), 1);
            } else {
                state.total = Math.max(payload.totalTicks(), 1);
            }
            state.reloading = true;
            state.remainingAtReceipt = remaining;
            state.reloadStamp = now;
            if (!wasReloading) {
                //Exactly one reload sound on the transition into reloading; progress updates that keep reloading=true never
                //replay it. Played at the shooter's real position so local and observer clients are spatially correct.
                Entity shooter = level.getEntity(payload.shooterId());
                if (shooter != null) {
                    GunSounds.playReload(level, shooter.getX(), shooter.getY(), shooter.getZ());
                }
            }
        } else {
            state.reloading = false;
            state.remainingAtReceipt = 0;
            state.total = 0;
            state.replacementCapacity = GunReloadPayload.NO_MAGAZINE;
            state.reloadStamp = now;
        }
        prune();
    }

    // ------------------------------------------------------------------ animation queries (any shooter)

    /**
     * {@return the decaying recoil impulse of the given shooter, {@code 0..1}}.
     *
     * @param shooter shooter UUID, or {@code null}
     */
    public static float recoilFor(@Nullable UUID shooter) {
        if (shooter == null) {
            return 0F;
        }
        ShooterState state = SHOOTERS.get(shooter);
        if (state == null || state.recoilStamp == Long.MIN_VALUE) {
            return 0F;
        }
        double age = elapsedTicks(state.recoilStamp);
        if (!Double.isFinite(age) || age < 0D || age >= RECOIL_TICKS) {
            return 0F;
        }
        return Math.min(1F, state.recoilImpulse * (float) (1D - age / RECOIL_TICKS));
    }

    /**
     * {@return whether the given shooter is authoritatively reloading}.
     *
     * @param shooter shooter UUID, or {@code null}
     */
    public static boolean isReloadingFor(@Nullable UUID shooter) {
        ShooterState state = shooter == null ? null : SHOOTERS.get(shooter);
        return state != null && state.reloading;
    }

    public static LoadingKind reloadKindFor(UUID shooter) {
        ShooterState state = SHOOTERS.get(shooter);
        return state == null || !state.reloading ? LoadingKind.NONE : state.kind;
    }
    public static int plannedRoundsFor(UUID shooter) {
        ShooterState state = SHOOTERS.get(shooter);
        return state == null || !state.reloading ? 0 : state.plannedRounds;
    }
    public static int replacementCapacityFor(UUID shooter) {
        ShooterState state = SHOOTERS.get(shooter);
        return state == null || !state.reloading ? GunReloadPayload.NO_MAGAZINE : state.replacementCapacity;
    }

    public static GunMode reloadModeFor(UUID shooter) {
        ShooterState state = SHOOTERS.get(shooter);
        return state == null ? GunMode.LASER : state.mode;
    }
    public static double reloadElapsedFor(UUID shooter) {
        ShooterState state = SHOOTERS.get(shooter);
        return state == null || !state.reloading ? 0 : Math.max(0, state.total - effectiveRemaining(state));
    }

    /**
     * {@return the visual reload progress of the given shooter, {@code 0..1}}.
     *
     * <p>The progress is interpolated from the authoritative receipt time. When the countdown reaches zero the progress
     * stops at {@code 1}; it never reports a completed reload on its own.
     *
     * @param shooter shooter UUID, or {@code null}
     */
    public static float reloadProgressFor(@Nullable UUID shooter) {
        ShooterState state = shooter == null ? null : SHOOTERS.get(shooter);
        if (state == null || !state.reloading || state.total <= 0) {
            return 0F;
        }
        double remaining = effectiveRemaining(state);
        double progress = 1D - remaining / state.total;
        if (!Double.isFinite(progress)) {
            return 0F;
        }
        return (float) Math.max(0D, Math.min(1D, progress));
    }

    /**
     * {@return the remaining reload ticks of the given shooter, {@code 0} when not reloading}.
     *
     * @param shooter shooter UUID, or {@code null}
     */
    public static int reloadRemainingFor(@Nullable UUID shooter) {
        ShooterState state = shooter == null ? null : SHOOTERS.get(shooter);
        if (state == null || !state.reloading) {
            return 0;
        }
        return (int) Math.ceil(effectiveRemaining(state));
    }

    /**
     * {@return the total reload ticks of the given shooter, {@code 0} when not reloading}.
     *
     * @param shooter shooter UUID, or {@code null}
     */
    public static int reloadTotalFor(@Nullable UUID shooter) {
        ShooterState state = shooter == null ? null : SHOOTERS.get(shooter);
        return state == null || !state.reloading ? 0 : state.total;
    }

    // ------------------------------------------------------------------ local player shortcuts (HUD, first person)

    /** {@return the recoil impulse of the local player, {@code 0..1}} */
    public static float recoil() {
        return recoilFor(localPlayerId());
    }

    /** {@return whether the local player has a server-confirmed reload in progress} */
    public static boolean isReloading() {
        return isReloadingFor(localPlayerId());
    }

    /** {@return the visual reload progress of the local player, {@code 0..1}} */
    public static float reloadProgress() {
        return reloadProgressFor(localPlayerId());
    }

    /** {@return remaining reload ticks of the local player, {@code 0} when not reloading} */
    public static int reloadRemaining() {
        return reloadRemainingFor(localPlayerId());
    }

    /** {@return total reload ticks of the local player, {@code 0} when not reloading} */
    public static int reloadTotal() {
        return reloadTotalFor(localPlayerId());
    }

    /** {@return the current authoritative failure message of the local player, or {@code null}} */
    @Nullable
    public static Component failureMessage() {
        String key = failureKey();
        return key == null ? null : Component.translatable(key);
    }

    /** HUD context changes never reset the recoil/reload animations of tracked shooters. */
    public static boolean isHudReloading() {
        observeHudContext();
        return hudReloadValid && isReloading();
    }

    @Nullable
    public static String failureKey() {
        observeHudContext();
        return failureKey == null || Util.getMillis() - failureStamp > FAILURE_LIFETIME_TICKS * MILLIS_PER_TICK ? null : failureKey;
    }

    private static void observeHudContext() {
        LocalPlayer player = Minecraft.getInstance().player;
        int slot = player == null ? -1 : player.getInventory().selected;
        ItemStack stack = player == null ? ItemStack.EMPTY : player.getMainHandItem();
        Item item = player == null ? null : player.getMainHandItem().getItem();
        GunMode mode = item instanceof MekaRifleItem ? GunState.getMode(player.getMainHandItem()) : null;
        if (stack != hudStack || slot != hudSlot || item != hudItem || mode != hudMode) {
            failureKey = null;
            hudReloadValid = false;
            hudSlot = slot;
            hudItem = item;
            hudStack = stack;
            hudMode = mode;
        }
    }

    // ------------------------------------------------------------------ lifecycle

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            if (world != null) {
                clear();
            }
            return;
        }
        syncWorld(level);
        RifleAim.tick(level);
        RifleShotEffects.tick(level);
        RifleCorrosionRenderer.tick(level);
        observeHudContext();
        if (failureKey != null && Util.getMillis() - failureStamp > FAILURE_LIFETIME_TICKS * MILLIS_PER_TICK) {
            failureKey = null;
        }
        prune();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        clear();
    }

    /** Drops every client gun state; used for world change, disconnect and login. */
    public static void clear() {
        world = null;
        SHOOTERS.clear();
        RifleAim.clear();
        failureKey = null;
        failureStamp = 0L;
        hudSlot = -1;
        hudItem = null;
        hudStack = ItemStack.EMPTY;
        hudMode = null;
        hudReloadValid = false;
        GunBeamRenderer.clearWorld();
        RifleShotEffects.clear();
        RifleCorrosionRenderer.clear();
        GunSounds.clear();
        dev.likeazusa2.mekanismarmory.client.gun.fx.RifleParticles.clear();
    }

    @EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class ReloadCleanup {
        private ReloadCleanup() { }
        @SubscribeEvent
        public static void modelsReloaded(net.neoforged.neoforge.client.event.ModelEvent.BakingCompleted event) {
            clear();
        }
    }

    // ------------------------------------------------------------------ internals

    static void ensureWorld(ClientLevel level) {
        syncWorld(level);
    }

    private static ShooterState state(UUID shooter) {
        ShooterState state = SHOOTERS.get(shooter);
        if (state == null) {
            state = new ShooterState();
            SHOOTERS.put(shooter, state);
        }
        return state;
    }

    /** {@return whether the payload's shooter id/UUID pair resolves in the current level} */
    private static boolean shooterMatches(ClientLevel level, int shooterId, UUID shooterUuid) {
        Entity entity = level.getEntity(shooterId);
        return entity != null && entity.getUUID().equals(shooterUuid);
    }

    private static double effectiveRemaining(ShooterState state) {
        double age = elapsedTicks(state.reloadStamp);
        if (!Double.isFinite(age) || age < 0D) {
            return Math.max(0, state.remainingAtReceipt);
        }
        return Math.max(0D, state.remainingAtReceipt - age);
    }

    private static double elapsedTicks(long stamp) {
        if (stamp == Long.MIN_VALUE) {
            return Double.POSITIVE_INFINITY;
        }
        return (Util.getMillis() - stamp) / MILLIS_PER_TICK;
    }

    /**
     * Drops finished, long-untouched entries and enforces the hard bound. Runs on the client thread only, so the map is
     * never iterated concurrently with a render query.
     */
    private static void prune() {
        if (SHOOTERS.isEmpty()) {
            return;
        }
        ClientLevel level = world;
        long now = Util.getMillis();
        Iterator<Map.Entry<UUID, ShooterState>> iterator = SHOOTERS.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, ShooterState> entry = iterator.next();
            ShooterState state = entry.getValue();
            boolean recoiling = state.recoilStamp != Long.MIN_VALUE
                  && now - state.recoilStamp < RECOIL_TICKS * MILLIS_PER_TICK;
            if (!state.reloading && !recoiling && now - state.lastTouch > IDLE_LIFETIME_MILLIS) {
                iterator.remove();
                continue;
            }
            if (state.reloading && elapsedTicks(state.reloadStamp) > Math.max(state.total, 1) + RELOAD_STALE_TICKS) {
                //The terminal message never arrived: drop the stale visual entry instead of showing a stuck reload forever.
                iterator.remove();
                continue;
            }
            if (level != null && state.entityId >= 0) {
                Entity entity = level.getEntity(state.entityId);
                if (entity == null || !entity.getUUID().equals(entry.getKey())) {
                    iterator.remove();
                }
            }
        }
        if (SHOOTERS.size() > MAX_TRACKED) {
            //Keep the most recently touched entries; never let a hostile packet stream grow the map without bound.
            SHOOTERS.entrySet().removeIf(entry -> now - entry.getValue().lastTouch > IDLE_LIFETIME_MILLIS);
            while (SHOOTERS.size() > MAX_TRACKED) {
                UUID oldest = null;
                long oldestTouch = Long.MAX_VALUE;
                for (Map.Entry<UUID, ShooterState> entry : SHOOTERS.entrySet()) {
                    if (entry.getValue().lastTouch < oldestTouch) {
                        oldestTouch = entry.getValue().lastTouch;
                        oldest = entry.getKey();
                    }
                }
                if (oldest == null) {
                    break;
                }
                SHOOTERS.remove(oldest);
            }
        }
    }

    private static void syncWorld(ClientLevel level) {
        if (world == level) {
            return;
        }
        clear();
        world = level;
    }

    /** {@return the UUID of the local player, or {@code null}} */
    @Nullable
    static UUID localPlayerId() {
        LocalPlayer local = Minecraft.getInstance().player;
        return local == null ? null : local.getUUID();
    }
}
