package dev.likeazusa2.mekanismarmory.common.sniper;

import dev.likeazusa2.mekanismarmory.common.pack.Ammo;
import dev.likeazusa2.mekanismarmory.common.pack.PackSupply;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.ElectromagneticProjectile;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.item.SniperMagazineItem;
import dev.likeazusa2.mekanismarmory.common.network.SniperNetwork;
import dev.likeazusa2.mekanismarmory.common.network.SniperStatePayload;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.weapon.MagazineReloadPlan;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.common.util.StorageUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Server-authoritative press/heartbeat/release and atomic five-round magazine reload runtime. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class SniperActions {
    public static final int CHARGE_TICKS = SniperShotSpec.CHARGE_TICKS;
    public static final int HEARTBEAT_INTERVAL_TICKS = 5;
    public static final int HEARTBEAT_TIMEOUT_TICKS = 15;
    public static final int FIRE_TICKS = 6;
    public static final int BOLT_TICKS = 24;
    public static final int TACTICAL_RELOAD_TICKS = 48;
    public static final int EMPTY_RELOAD_TICKS = 64;
    private static final String FAILURE_PREFIX = "message.mekanismarmory.sniper.";
    private static final Logger LOGGER = LoggerFactory.getLogger("MekanismArmory/Sniper");
    private static final Map<ServerPlayer, Session> SESSIONS = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Long> STOPPED_HOLDS = new IdentityHashMap<>();
    private static long sequence;

    private SniperActions() {
    }

    /** true = press/heartbeat; false = a real release, the only operation allowed to launch a charged shot. */
    public static void setCharging(ServerPlayer player, boolean charging) {
        if (player == null) return;
        long now = now(player);
        if (!charging) {
            STOPPED_HOLDS.remove(player);
            Session session = SESSIONS.get(player);
            if (session == null || !session.charging()) return;
            boolean fire = session.valid(player) && now - session.lastContact <= HEARTBEAT_TIMEOUT_TICKS
                  && now - session.chargeStart >= CHARGE_TICKS && SniperState.getReadyUntil(session.stack) <= now;
            if (fire) {
                fire(player, session, now);
            } else {
                transition(session, SniperPhase.IDLE, now, 0);
            }
            announce(player, session, now);
            return;
        }
        Long stopped = STOPPED_HOLDS.get(player);
        if (stopped != null) {
            if (now - stopped <= HEARTBEAT_TIMEOUT_TICKS) {
                STOPPED_HOLDS.put(player, now);
                return;
            }
            STOPPED_HOLDS.remove(player);
        }
        Session session = liveSession(player, now);
        if (session == null || STOPPED_HOLDS.containsKey(player)) return;
        advance(player, session, now);
        if (session.charging()) {
            if (now - session.lastContact > HEARTBEAT_TIMEOUT_TICKS) {
                transition(session, SniperPhase.IDLE, now, 0);
                announce(player, session, now);
            } else {
                session.lastContact = now;
                return;
            }
        }
        if (session.committing) {
            failure(player, session, now, "busy");
            return;
        }
        if (session.reloading()) {
            failure(player, session, now, "reloading");
            return;
        }
        if (SniperState.getReadyUntil(session.stack) > now) {
            failure(player, session, now, "recovering");
            return;
        }
        session.chargeStart = now;
        session.lastContact = now;
        transition(session, SniperPhase.CHARGING, now, CHARGE_TICKS);
        announce(player, session, now);
    }

    /** Explicit cancellation is never routed through release, including a fully charged hold. */
    public static void cancel(ServerPlayer player) {
        if (player == null) return;
        long now = now(player);
        STOPPED_HOLDS.put(player, now);
        Session session = SESSIONS.get(player);
        if (session != null && (session.charging() || session.reloading())) {
            session.reload = null;
            transition(session, SniperPhase.IDLE, now, 0);
            announce(player, session, now);
        }
    }

    public static boolean isCharging(ServerPlayer player) {
        Session session = SESSIONS.get(player);
        return session != null && session.charging() && session.valid(player)
              && now(player) - session.lastContact <= HEARTBEAT_TIMEOUT_TICKS;
    }

    public static boolean isReloading(ServerPlayer player) {
        Session session = SESSIONS.get(player);
        return session != null && session.reloading() && session.valid(player);
    }

    public static int chargeTicks(ServerPlayer player) {
        Session session = SESSIONS.get(player);
        return isCharging(player) ? (int) Math.min(CHARGE_TICKS, Math.max(0, now(player) - session.chargeStart)) : 0;
    }

    public static SniperPhase phase(ServerPlayer player) {
        Session session = SESSIONS.get(player);
        return session != null && session.valid(player) ? session.phase : SniperPhase.IDLE;
    }

    public static int reloadTicksRemaining(ServerPlayer player) {
        Session session = SESSIONS.get(player);
        return isReloading(player) ? (int) Math.max(0, session.phaseStart + session.duration - now(player)) : 0;
    }

    /** Reload cancels a charge first. Required inputs are frozen and revalidated each tick and at completion. */
    public static void reload(ServerPlayer player) {
        if (player == null) return;
        reload(player, SniperState.getAmmoType(player.getMainHandItem()), true);
    }

    public static void reload(ServerPlayer player, SniperAmmoType targetType) {
        reload(player, targetType, false);
    }

    private static void reload(ServerPlayer player, SniperAmmoType targetType, boolean automatic) {
        if (player == null) return;
        long now = now(player);
        STOPPED_HOLDS.put(player, now);
        Session session = liveSession(player, now);
        if (session == null) return;
        if (session.charging()) transition(session, SniperPhase.IDLE, now, 0);
        advance(player, session, now);
        if (session.committing) { failure(player, session, now, "busy"); return; }
        if (session.reloading()) { failure(player, session, now, "reloading"); return; }
        if (SniperState.getReadyUntil(session.stack) > now) { failure(player, session, now, "recovering"); return; }
        int loadedRounds = SniperState.getRounds(session.stack);
        boolean sameAmmo = SniperState.getAmmoType(session.stack) == targetType;
        if (sameAmmo && loadedRounds == SniperMagazineItem.CAPACITY) {
            announce(player, session, now);
            return;
        }
        boolean empty = loadedRounds == 0;
        MagazineReloadPlan plan = MagazineReloadPlan.quote(player.getInventory(), session.stack, SniperState.getMagazine(session.stack),
              new MagazineReloadPlan.Magazine() {
                  public boolean accepts(ItemStack stack) { return stack.getItem() instanceof SniperMagazineItem && stack.getCount() == 1; }
                  public boolean typeMatches(ItemStack stack) { return SniperState.getAmmoType(stack) == targetType; }
                  public int rounds(ItemStack stack) { return SniperState.getRounds(stack); }
                  public int capacity(ItemStack stack) { return SniperMagazineItem.CAPACITY; }
                  public void fill(ItemStack stack, int rounds) { SniperState.setAmmoType(stack, targetType); SniperState.setRounds(stack, rounds); }
              }, stack -> targetType == SniperAmmoType.STARPIERCER ? stack.is(ArmorySniperItems.STARPIERCER_ROUND)
                    : stack.is(ArmorySniperItems.NULLPOINT_ROUND), 24, 8, empty ? EMPTY_RELOAD_TICKS : TACTICAL_RELOAD_TICKS);
        if (plan == null) {
            failure(player, session, now, "no_replacement");
            announce(player, session, now);
            return;
        }
        if (automatic && sameAmmo && plan.isRedundantSwap(loadedRounds)) {
            announce(player, session, now);
            return;
        }
        session.reload = new Reload(plan, targetType, SniperState.getAmmoPreference(session.stack));
        SniperPhase phase = switch (plan.kind()) {
            case LOOSE -> SniperPhase.RELOAD_LOOSE;
            case FILL_SWAP -> SniperPhase.RELOAD_FILL_SWAP;
            default -> empty ? SniperPhase.RELOAD_EMPTY : SniperPhase.RELOAD_TACTICAL;
        };
        transition(session, phase, now, plan.duration());
        ArmorySounds.play(player, ArmorySounds.SNIPER_MAG_OUT, .57F);
        announce(player, session, now);
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        long now = now(player);
        Long stopped = STOPPED_HOLDS.get(player);
        if (stopped != null && now - stopped > HEARTBEAT_TIMEOUT_TICKS) STOPPED_HOLDS.remove(player);
        Session previous = SESSIONS.get(player);
        Session session = liveSession(player, now);
        if (session == null) return;
        boolean changed = advance(player, session, now);
        if (session.reloading() && !session.reload.valid(player, session.stack)) {
            session.reload = null;
            transition(session, SniperPhase.IDLE, now, 0);
            changed = true;
        }
        if (session.charging() && now - session.lastContact > HEARTBEAT_TIMEOUT_TICKS) {
            transition(session, SniperPhase.IDLE, now, 0);
            changed = true;
        }
        if (session.phase == SniperPhase.CHARGING && now - session.chargeStart >= CHARGE_TICKS) {
            transition(session, SniperPhase.CHARGED, session.chargeStart + CHARGE_TICKS, 0);
            changed = true;
        }
        if (session.reloading() && now >= session.phaseStart + session.duration) {
            boolean complete = completeReload(player, session);
            session.reload = null;
            transition(session, SniperPhase.IDLE, now, 0);
            if (complete) ArmorySounds.play(player, ArmorySounds.SNIPER_MAG_IN, .66F);
            else failure(player, session, now, "no_replacement");
            changed = true;
        }
        if (session != previous || changed || session.phase != SniperPhase.IDLE && now - session.lastSync >= 5) {
            announce(player, session, now);
        }
    }

    private static boolean fire(ServerPlayer player, Session session, long now) {
        SniperShotSpec spec = SniperShotSpec.forStack(session.stack);
        ItemStack magazine = SniperState.getMagazine(session.stack);
        if (magazine.isEmpty() || SniperState.getRounds(magazine) < 1) {
            failure(player, session, now, "no_ammo");
            return false;
        }
        IEnergyContainer energy = StorageUtils.getEnergyContainer(session.stack, 0);
        if (energy == null || energy.extract(spec.energyCost(), Action.SIMULATE, AutomationType.MANUAL) != spec.energyCost()) {
            failure(player, session, now, "no_energy");
            return false;
        }
        try (var omegaShot = dev.likeazusa2.mekanismarmory.common.omega.ability.OmegaAbilities.beforeShot(player, session.stack)) {
        ElectromagneticProjectile projectile;
        try {
            projectile = ElectromagneticProjectile.create(session.level, player, spec);
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not configure sniper projectile", exception);
            failure(player, session, now, "busy");
            return false;
        }
        long energyDebit = 0;
        int roundDebit = 0;
        boolean spawned = false;
        session.committing = true;
        try {
            energyDebit = energy.extract(spec.energyCost(), Action.EXECUTE, AutomationType.MANUAL);
            if (energyDebit != spec.energyCost()) {
                failure(player, session, now, "no_energy");
                return false;
            }
            // Re-read after the real energy extraction: the exact simulated magazine must still be present.
            if (!session.valid(player) || !ItemStack.matches(SniperState.getMagazine(session.stack), magazine)) {
                failure(player, session, now, "no_ammo");
                return false;
            }
            SniperState.setRounds(session.stack, SniperState.getRounds(session.stack) - 1);
            roundDebit = 1;
            spawned = session.level.addFreshEntity(projectile) || projectile.isAddedToLevel();
            if (!spawned) failure(player, session, now, "busy");
        } catch (RuntimeException | Error exception) {
            spawned |= projectile.isAddedToLevel();
            LOGGER.warn("Sniper launch {}", spawned ? "joined before an exception" : "was refused and will be refunded", exception);
        } finally {
            session.committing = false;
            if (!spawned) {
                refund(session.stack, energyDebit, roundDebit);
                projectile.discard();
            } else {
                // The durable deadline is written only after an accepted spawn, in the overworld's persistent game clock.
                SniperState.setReadyUntil(session.stack, now + spec.recoveryTicks());
                session.shotStart = now;
                session.shotRecovery = spec.recoveryTicks();
                transition(session, SniperPhase.FIRE, now, FIRE_TICKS);
                player.stopUsingItem();
                player.getInventory().setChanged();
                player.containerMenu.broadcastChanges();
                dev.likeazusa2.mekanismarmory.common.omega.ability.OmegaAbilities.afterSuccessfulShot(player, session.stack, projectile.getUUID());
                PackSupply.replenish(player, session.stack, spec.ammoType() == SniperAmmoType.NULLPOINT ? Ammo.PHASE : Ammo.STAR);
                SniperFeedback.release(projectile, player);
                dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.verified(player, "ch2_sniper");
            }
        }
        return spawned;
        }
    }

    /** Add only actual debits to the same weapon's CURRENT containers; never restore captured balances or magazines. */
    private static void refund(ItemStack weapon, long energyDebit, int roundDebit) {
        if (energyDebit > 0) {
            IEnergyContainer current = StorageUtils.getEnergyContainer(weapon, 0);
            if (current != null) {
                long stored = current.getEnergy();
                long room = Math.max(0, current.getMaxEnergy() - stored);
                current.setEnergy(stored + Math.min(energyDebit, room));
            }
        }
        if (roundDebit > 0) {
            ItemStack current = SniperState.getMagazine(weapon);
            if (!current.isEmpty()) SniperState.setRounds(weapon, Math.min(SniperMagazineItem.CAPACITY,
                  SniperState.getRounds(current) + roundDebit));
        }
    }

    private static boolean completeReload(ServerPlayer player, Session session) {
        Reload reload = session.reload;
        if (reload == null || !session.valid(player)) return false;
        if (!reload.valid(player, session.stack)) return false;
        reload.plan.commit(player.getInventory(), magazine -> SniperState.setMagazine(session.stack, magazine));
        SniperState.setAmmoPreference(session.stack, reload.type);
        player.containerMenu.broadcastChanges();
        return true;
    }

    /** Advances cosmetic phases from a fixed launch time; module edits cannot change an in-progress quote. */
    private static boolean advance(ServerPlayer player, Session session, long now) {
        SniperPhase oldPhase = session.phase;
        if (session.phase == SniperPhase.FIRE && now >= session.shotStart + FIRE_TICKS) {
            transition(session, SniperPhase.BOLT, session.shotStart + FIRE_TICKS, BOLT_TICKS);
            if (now < session.phaseStart + BOLT_TICKS) ArmorySounds.play(player, ArmorySounds.SNIPER_BOLT, .62F);
        }
        if (session.phase == SniperPhase.BOLT && now >= session.shotStart + FIRE_TICKS + BOLT_TICKS) {
            long start = session.shotStart + FIRE_TICKS + BOLT_TICKS;
            transition(session, SniperPhase.RECOVERY, start, session.shotRecovery - FIRE_TICKS - BOLT_TICKS);
        }
        if (session.phase == SniperPhase.RECOVERY && now >= SniperState.getReadyUntil(session.stack)) {
            transition(session, SniperPhase.IDLE, now, 0);
        }
        return oldPhase != session.phase;
    }

    private static Session liveSession(ServerPlayer player, long now) {
        Session session = SESSIONS.get(player);
        if (session != null && !session.valid(player)) {
            if (session.charging()) STOPPED_HOLDS.put(player, now);
            session.reload = null;
            transition(session, SniperPhase.IDLE, now, 0);
            announce(player, session, now);
            SESSIONS.remove(player);
            session = null;
        }
        if (!playable(player) || !(player.getMainHandItem().getItem() instanceof MekaSniperItem)) return null;
        if (session == null) {
            session = new Session(player, now);
            long ready = SniperState.getReadyUntil(session.stack);
            if (ready > now) transition(session, SniperPhase.RECOVERY, now, (int) Math.min(40, ready - now));
            SESSIONS.put(player, session);
        }
        return session;
    }

    private static boolean playable(Player player) {
        return player.isAlive() && !player.isDeadOrDying() && !player.isRemoved() && player.isAddedToLevel()
              && !player.isSpectator() && player.containerMenu == player.inventoryMenu;
    }

    private static long now(ServerPlayer player) {
        // Same clock in every dimension; switching levels and reconnecting never subtracts an unrelated level's time.
        return player.serverLevel().getServer().overworld().getGameTime();
    }

    private static void transition(Session session, SniperPhase phase, long start, int duration) {
        session.phase = phase;
        session.phaseStart = start;
        session.duration = duration;
    }

    private static SniperStatePayload snapshot(ServerPlayer player, Session session, long now, String failure) {
        int charge = session.charging() ? (int) Math.min(CHARGE_TICKS, Math.max(0, now - session.chargeStart)) : 0;
        return new SniperStatePayload(player.getId(), player.getUUID(), session.id, ++sequence, session.phase, now,
              session.phaseStart, session.duration, charge, failure, session.reload == null ? 0 : session.reload.plan.plannedRounds(),
              session.reload == null ? SniperState.getAmmoType(session.stack) : session.reload.type);
    }

    private static void announce(ServerPlayer player, Session session, long now) {
        session.lastSync = now;
        try {
            SniperNetwork.broadcast(player, snapshot(player, session, now, ""));
        } catch (RuntimeException exception) {
            LOGGER.warn("Sniper state announcement failed", exception);
        }
    }

    private static void failure(ServerPlayer player, Session session, long now, String failure) {
        // Failure packets carry exactly the existing phase/start; they cannot replay a fire/reload animation.
        if (now - session.lastFailure < 10) return;
        session.lastFailure = now;
        try {
            SniperNetwork.send(player, snapshot(player, session, now, FAILURE_PREFIX + failure));
            if (failure.equals("no_ammo")) ArmorySounds.warning(player, ArmorySounds.WEAPON_EMPTY);
            else if (failure.equals("no_energy")) ArmorySounds.warning(player, ArmorySounds.WEAPON_POWER_LOW);
        } catch (RuntimeException exception) {
            LOGGER.warn("Sniper failure announcement failed", exception);
        }
    }

    private static void forget(ServerPlayer player) {
        Session session = SESSIONS.remove(player);
        STOPPED_HOLDS.remove(player);
        if (session != null) {
            session.reload = null;
            transition(session, SniperPhase.IDLE, now(player), 0);
            announce(player, session, now(player));
        }
        // Never remove the weapon's persisted ready-until component.
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) tick(player);
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer target) {
            long now = now(target);
            Session session = liveSession(target, now);
            if (session != null) {
                advance(target, session, now);
                SniperNetwork.send(observer, snapshot(target, session, now, ""));
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) forget(player);
    }

    @SubscribeEvent
    public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) forget(player);
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer player) forget(player);
        if (event.getEntity() instanceof ServerPlayer player) forget(player);
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) forget(player);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        for (ServerPlayer player : new ArrayList<>(SESSIONS.keySet())) {
            if (SESSIONS.get(player).level == event.getLevel()) forget(player);
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        SESSIONS.clear();
        STOPPED_HOLDS.clear();
        sequence = 0;
    }

    private static final class Session {
        private final ServerLevel level;
        private final ItemStack stack;
        private final UUID id;
        private final int slot;
        private SniperPhase phase = SniperPhase.IDLE;
        private long phaseStart;
        private int duration;
        private long chargeStart;
        private long lastContact;
        private long shotStart;
        private int shotRecovery;
        private long lastSync;
        private long lastFailure = -10;
        private boolean committing;
        private Reload reload;

        private Session(ServerPlayer player, long now) {
            level = player.serverLevel();
            stack = player.getMainHandItem();
            id = SniperState.ensureWeaponId(stack);
            slot = player.getInventory().selected;
            phaseStart = now;
            lastSync = now - 5;
        }

        private boolean valid(ServerPlayer player) {
            return playable(player) && player.level() == level && player.getMainHandItem() == stack
                  && player.getInventory().selected == slot && id.equals(SniperState.getWeaponId(stack));
        }

        private boolean charging() { return phase == SniperPhase.CHARGING || phase == SniperPhase.CHARGED; }
        private boolean reloading() { return phase == SniperPhase.RELOAD_TACTICAL || phase == SniperPhase.RELOAD_EMPTY
              || phase == SniperPhase.RELOAD_LOOSE || phase == SniperPhase.RELOAD_FILL_SWAP; }
    }

    private record Reload(MagazineReloadPlan plan, SniperAmmoType type, SniperAmmoType preference) {
        private boolean valid(ServerPlayer player, ItemStack stack) {
            return SniperState.getAmmoPreference(stack) == preference
                  && plan.valid(player.getInventory(), stack, SniperState.getMagazine(stack));
        }
    }
}
