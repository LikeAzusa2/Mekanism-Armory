package dev.likeazusa2.mekanismarmory.common.pistol;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.StarPulse;
import dev.likeazusa2.mekanismarmory.common.module.PistolModule;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork.Intent;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork.Mark;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork.State;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import dev.likeazusa2.mekanismarmory.common.weapon.MagazineReloadPlan;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.common.util.StorageUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class PistolActions {
    public static final int SCAN_COST = 1_000;
    public static final int DIRECT_COST = 20_000;
    public static final int MARK_COST = 40_000;
    public static final int STEP = 2;
    public static final int RECOVERY = 4;
    private static final Map<ServerPlayer, Session> ACTIVE = new IdentityHashMap<>();
    private static final Map<ServerPlayer, Long> LAST_INPUT = new IdentityHashMap<>();
    private static final Map<ServerPlayer, List<StarPulse>> FLIGHTS = new IdentityHashMap<>();
    private static long sequence;

    private PistolActions() {
    }

    private static long now(ServerPlayer player) {
        return player.serverLevel().getServer().overworld().getGameTime();
    }

    private static boolean playable(ServerPlayer player) {
        return player.getMainHandItem().getItem() instanceof MekaPistolItem && player.isAlive()
              && !player.isDeadOrDying() && !player.isRemoved() && player.isAddedToLevel() && !player.isSpectator()
              && player.containerMenu == player.inventoryMenu;
    }

    public static void autoSwap(ServerPlayer player) {
        if (!playable(player)) return;
        Session s = session(player);
        if (s.committing || s.reload != null || s.pending != 0) return;
        var plan = PistolReload.quote(player.getInventory(), s.weapon, PistolReload.AUTO);
        if (plan == null) return;
        s.stopScan();
        s.reload = plan;
        s.start = now(player);
        sound(player, ArmorySounds.PISTOL_MAG_OUT.get(), .46F, 1F);
        s.send(player, 0);
    }

    public static void input(ServerPlayer player, Intent intent) {
        if (intent.sequence() <= LAST_INPUT.getOrDefault(player, -1L)) return;
        LAST_INPUT.put(player, intent.sequence());
        if (intent.key() == PistolNetwork.Key.CANCEL) {
            cancel(player);
            return;
        }
        if (!playable(player) || intent.selected() != player.getInventory().selected) return;
        Session s = session(player);
        if (s.committing || s.reload != null || s.pending != 0) return;
        long now = now(player);
        if (intent.key() == PistolNetwork.Key.RELOAD) {
            s.stopScan();
            s.reload = PistolReload.quote(player.getInventory(), s.weapon, intent.spare());
            s.start = now;
            if (s.reload == null) {
                s.message(player, PistolReload.failure(player.getInventory(), s.weapon, intent.spare()), false);
            } else {
                sound(player, ArmorySounds.PISTOL_MAG_OUT.get(), .46F, 1F);
            }
            s.send(player, 0);
            return;
        }
        if (now < s.weapon.getOrDefault(PistolState.READY_UNTIL, 0L)) return;
        s.syncLimit(player);
        int frozen = 0;
        boolean disconnected = false;
        for (int i = 0; i < s.scan.limit(); i++) {
            if (s.scan.lost(i)) disconnected = true;
            else if (s.scan.ready(i)) frozen |= 1 << i;
        }
        if (frozen == 0) {
            if (disconnected || intent.key() == PistolNetwork.Key.FIRE_MARKED) {
                s.failure(player, "no_target");
            } else if (emit(player, s, null, PistolScan.BASE_SLOTS)) {
                s.endQueue();
                s.send(player, PistolNetwork.DIRECT_SHOT);
            }
            return;
        }
        IEnergyContainer energy = StorageUtils.getEnergyContainer(s.weapon, 0);
        int rounds = PistolState.rounds(s.weapon);
        int budget = (int) Math.min(Math.min(rounds, s.scan.limit() - flights(player)), energy == null ? 0 : energy.getEnergy() / markedCost(s.weapon));
        if (budget <= 0) {
            if (rounds == 0) s.failure(player, "no_ammo");
            else if (flights(player) < s.scan.limit()) s.failure(player, "no_energy");
            return;
        }
        for (int i = 0; i < s.scan.limit(); i++) {
            if ((frozen & 1 << i) != 0 && budget > 0) {
                s.pending |= 1 << i;
                budget--;
            }
        }
        s.next = now;
        step(player, s, now);
    }

    /** Queue membership is frozen. An invalid slot consumes its time, never an extra round. */
    private static void step(ServerPlayer player, Session s, long now) {
        if (now < s.next) return;
        int slot = Integer.numberOfTrailingZeros(s.pending);
        LivingEntity target = s.scan.target(slot);
        boolean usable = target != null && !s.scan.lost(slot) && PistolScan.canRelease(player, target);
        s.pending &= ~(1 << slot);
        if (!usable) s.scan.clear(slot);
        s.next = now + STEP;
        if (!usable) s.failure(player, "no_target");
        boolean success = usable && emit(player, s, target, slot);
        if (s.pending == 0) s.endQueue();
        s.send(player, success ? slot + 1 : 0);
    }

    private static int markedCost(ItemStack weapon) {
        return MARK_COST + PistolModule.shotSurcharge(PistolModule.bonusDamage(weapon));
    }

    private static boolean emit(ServerPlayer player, Session s, @Nullable LivingEntity target, int slot) {
        if (flights(player) >= (target == null ? PistolScan.BASE_SLOTS : s.scan.limit()) || !s.valid(player)) return false;
        ItemStack before = PistolState.magazine(s.weapon);
        if (before.isEmpty() || PistolState.rounds(before) == 0) {
            s.failure(player, before.isEmpty() ? "no_magazine" : "no_ammo");
            return false;
        }
        int bonus = target == null ? 0 : PistolModule.bonusDamage(s.weapon);
        int cost = target == null ? DIRECT_COST : MARK_COST + PistolModule.shotSurcharge(bonus);
        IEnergyContainer energy = StorageUtils.getEnergyContainer(s.weapon, 0);
        if (energy == null || energy.extract(cost, Action.SIMULATE, AutomationType.MANUAL) != cost) {
            s.failure(player, "no_energy");
            return false;
        }
        StarPulse pulse = StarPulse.create(player, target, slot, bonus);
        ItemStack after = before.copy();
        PistolState.setRounds(after, PistolState.rounds(after) - 1);
        boolean spawned = false;
        boolean debited = false;
        long paid = 0;
        s.committing = true;
        try {
            paid = energy.extract(cost, Action.EXECUTE, AutomationType.MANUAL);
            if (paid != cost || !s.valid(player) || !ItemStack.matches(before, PistolState.magazine(s.weapon))) return false;
            PistolState.install(s.weapon, after);
            debited = true;
            spawned = s.level.addFreshEntity(pulse) || pulse.isAddedToLevel();
        } finally {
            spawned |= pulse.isAddedToLevel();
            if (spawned) {
                FLIGHTS.computeIfAbsent(player, p -> new ArrayList<>(PistolScan.MAX_SLOTS)).add(pulse);
                s.weapon.set(PistolState.READY_UNTIL, now(player) + RECOVERY);
            } else {
                if (debited && ItemStack.matches(after, PistolState.magazine(s.weapon))) PistolState.install(s.weapon, before);
                if (paid > 0) energy.insert(paid, Action.EXECUTE, AutomationType.MANUAL);
            }
            s.committing = false;
        }
        if (spawned) {
            dev.likeazusa2.mekanismarmory.common.pack.PackSupply.shot(player, s.weapon, null);
            sound(player, ArmorySounds.PISTOL_FIRE.get(), .64F, .98F + .012F * slot);
        }
        return spawned;
    }

    private static void sound(ServerPlayer player, net.minecraft.sounds.SoundEvent sound, float volume, float pitch) {
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(), sound, SoundSource.PLAYERS, volume, pitch);
    }

    public static int flights(ServerPlayer player) {
        List<StarPulse> live = FLIGHTS.get(player);
        if (live == null) return 0;
        live.removeIf(p -> !p.flying() || !p.isAddedToLevel());
        if (live.isEmpty()) FLIGHTS.remove(player);
        return live.size();
    }

    public static boolean reloading(ServerPlayer player) {
        Session s = ACTIVE.get(player);
        return s != null && s.reload != null;
    }

    private static Session session(ServerPlayer player) {
        Session old = ACTIVE.get(player);
        if (old != null && !old.valid(player)) cancel(player);
        return ACTIVE.computeIfAbsent(player, Session::new);
    }

    public static void tick(ServerPlayer player) {
        if (FLIGHTS.containsKey(player)) flights(player);
        Session s = ACTIVE.get(player);
        if (s != null && !s.valid(player)) {
            cancel(player);
            return;
        }
        if (s == null) {
            if (!playable(player)) return;
            s = session(player);
        }
        if (s.committing) return;
        long now = now(player);
        if (s.reload != null) {
            MagazineReloadPlan plan = s.reload;
            if (!plan.valid(player.getInventory(), s.weapon, PistolState.magazine(s.weapon))) {
                s.failure(player, "cancelled");
                cancel(player);
            } else if (now - s.start >= plan.duration()) {
                ItemStack pistol = s.weapon;
                plan.commit(player.getInventory(), mag -> PistolState.install(pistol, mag));
                sound(player, ArmorySounds.PISTOL_MAG_IN.get(), .54F, 1F);
                cancel(player);
            }
            return;
        }
        s.syncLimit(player);
        if (s.pending != 0) {
            step(player, s, now);
            return;
        }
        if ((now + player.getId()) % PistolScan.INTERVAL != 0 || s.lastScan == now) return;
        s.lastScan = now;
        PistolScan.Filters filters = PistolScan.Filters.of(player);
        IEnergyContainer energy = StorageUtils.getEnergyContainer(s.weapon, 0);
        int saved = PistolModule.ticksSaved(s.weapon);
        int extra = PistolModule.extraDegrees(s.weapon);
        int cost = SCAN_COST + PistolModule.scanSurcharge(saved, extra, s.scan.limit());
        // Passive scanning stays silent when empty or when all categories are disabled.
        if (!filters.any() || PistolState.rounds(s.weapon) <= 0 || energy == null
              || energy.getEnergy() < cost + markedCost(s.weapon)) {
            if (s.scanning) {
                s.stopScan();
                s.send(player, 0);
            }
            return;
        }
        s.scan.update(player, now, filters, saved, extra);
        if (s.scan.hasVisibleTarget()) {
            long paid = energy.extract(cost, Action.EXECUTE, AutomationType.MANUAL);
            if (paid != cost) {
                if (paid > 0) energy.insert(paid, Action.EXECUTE, AutomationType.MANUAL);
                s.stopScan();
                s.send(player, 0);
                return;
            }
        }
        s.scanning = true;
        s.send(player, 0);
    }

    public static void cancel(ServerPlayer player) {
        Session s = ACTIVE.remove(player);
        if (s != null && (s.scanning || s.reload != null)) {
            s.stopScan();
            s.reload = null;
            s.send(player, 0);
        }
    }

    private static void forget(ServerPlayer player) {
        ACTIVE.remove(player);
        LAST_INPUT.remove(player);
        FLIGHTS.remove(player);
    }

    @SubscribeEvent
    public static void afterTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) tick(player);
    }

    @SubscribeEvent
    public static void onTrack(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer player) {
            Session s = ACTIVE.get(player);
            if (s != null && s.valid(player)) PacketDistributor.sendToPlayer(observer, s.snapshot(player, 0).appearance());
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) forget(player);
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) cancel(player);
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer old) forget(old);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            ACTIVE.values().removeIf(s -> s.level == level);
            LAST_INPUT.keySet().removeIf(player -> player.level() == level);
            FLIGHTS.keySet().removeIf(player -> player.level() == level);
        }
    }

    @SubscribeEvent
    public static void onStop(ServerStoppingEvent event) {
        ACTIVE.clear();
        LAST_INPUT.clear();
        FLIGHTS.clear();
        sequence = 0;
    }

    private static final class Session {
        final ItemStack weapon;
        final ServerLevel level;
        final int selected;
        final PistolScan scan = new PistolScan();
        MagazineReloadPlan reload;
        long start;
        boolean scanning;
        boolean committing;
        long lastScan = -1;
        long next;
        int pending;
        int publicFlags;
        long nextMessage;
        long lastBroadcast = -1;
        List<Mark> lastMarks = List.of();

        Session(ServerPlayer player) {
            weapon = player.getMainHandItem();
            level = player.serverLevel();
            selected = player.getInventory().selected;
        }

        boolean valid(ServerPlayer player) {
            return playable(player) && player.level() == level && player.getInventory().selected == selected
                  && weapon == player.getMainHandItem() && weapon.getCount() == 1;
        }

        void syncLimit(ServerPlayer player) {
            int limit = PistolModule.targetLimit(weapon);
            int previous = scan.limit();
            if (previous == limit) return;
            scan.setLimit(limit);
            if (limit < previous) {
                // A live downgrade may cancel pending slots but must never retarget a queued shot.
                pending &= (1 << limit) - 1;
                if (scanning) send(player, 0);
            }
        }

        void endQueue() {
            // Only the burst ends. Keep valid marks, including slots outside this burst's budget.
            if (!scanning) return;
            IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
            if (PistolState.rounds(weapon) == 0 || energy == null || energy.getEnergy() < markedCost(weapon)) {
                stopScan();
            }
        }

        void stopScan() {
            scanning = false;
            pending = 0;
            scan.clear();
        }

        void failure(ServerPlayer player, String key) {
            message(player, key, true);
        }

        void message(ServerPlayer player, String key, boolean firing) {
            long tick = now(player);
            if (tick >= nextMessage) {
                nextMessage = tick + 12;
                player.displayClientMessage(Component.translatable("message.mekanismarmory.pistol." + key), true);
                if (firing) {
                    if (key.equals("no_energy")) ArmorySounds.warning(player, ArmorySounds.WEAPON_POWER_LOW);
                    else if (key.equals("no_ammo") || key.equals("no_magazine")) ArmorySounds.warning(player, ArmorySounds.WEAPON_EMPTY);
                }
            }
        }

        State snapshot(ServerPlayer player, int shot) {
            long tick = now(player);
            List<Mark> marks = new ArrayList<>(scan.limit());
            int lights = 0;
            for (int i = 0; i < scan.limit(); i++) {
                LivingEntity target = scan.target(i);
                if (target == null) continue;
                int progress = scan.progress(i, tick);
                if (progress == PistolScan.LOCK_TICKS) lights |= 1 << i;
                marks.add(new Mark(i, scan.lost(i) ? 0 : target.getId(), progress));
            }
            int duration = reload == null ? 0 : reload.duration();
            int planned = reload == null ? 0 : reload.plannedRounds();
            return new State(player.getId(), selected, ++sequence, tick, scanning, lights, shot,
                  reload == null ? LoadingKind.NONE : reload.kind(), Math.clamp(tick - start, 0, duration), duration, planned, marks);
        }

        void send(ServerPlayer player, int shot) {
            State snapshot = snapshot(player, shot);
            int flags = snapshot.lights() | ((scanning ? 1 : 0) | (reload != null ? 2 : 0)) << PistolScan.MAX_SLOTS;
            // Stable locks need no per-scan traffic. Refresh both views before the client timeout.
            boolean broadcast = flags != publicFlags || shot != 0 || lastBroadcast < 0 || snapshot.time() - lastBroadcast >= 60;
            if (!broadcast && lastMarks.equals(snapshot.marks())) return;
            PistolNetwork.send(player, snapshot, broadcast);
            if (broadcast) lastBroadcast = snapshot.time();
            lastMarks = snapshot.marks();
            publicFlags = flags;
        }
    }
}
