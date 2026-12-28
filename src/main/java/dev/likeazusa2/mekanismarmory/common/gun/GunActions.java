package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.common.pack.PackStock;
import dev.likeazusa2.mekanismarmory.common.pack.PackSupply;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.GunProjectile;
import dev.likeazusa2.mekanismarmory.common.item.GunCanisterItem;
import dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.module.RadiationProjectionUnit;
import dev.likeazusa2.mekanismarmory.common.network.GunNetwork;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.weapon.MagazineReloadPlan;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.api.energy.IEnergyContainer;
import mekanism.common.attachments.containers.ContainerType;
import mekanism.common.capabilities.Capabilities;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.util.StorageUtils;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-authoritative runtime of the Meka-Rifle: the firing latch, the per-weapon shot cooldown, the atomic reload and the
 * one-shot resource transaction.
 *
 * <h2>Firing latch</h2>
 * The client only sends an intent ({@code FIRE_DOWN}, {@code FIRE_UP}, {@code RELOAD}, {@code CANCEL_RELOAD}); every number
 * of a shot is derived on the server from the exact main-hand rifle stack, the selected mode, the server-side eye/look of the
 * player and the current native module configuration. {@link #setFiring(ServerPlayer, boolean)} with {@code true} is both the initial press and the
 * 5-tick heartbeat: it (re-)arms the latch with the game time of the last contact, and a press that opens a new latch fires
 * through {@link #tryFire(ServerPlayer)} immediately. A latch is dropped by the heartbeat timing out
 * ({@value #HEARTBEAT_TIMEOUT_TICKS} ticks without contact), by {@code FIRE_UP}, by an open menu, by a mode/slot/stack/level
 * change, by death and by logout. The native player tick then fires every shot that is due on real game ticks, so a heartbeat
 * can never bypass the per-weapon shot interval.
 *
 * <h2>Stopped hold</h2>
 * A latch that lost its live weapon, slot, level or <em>effective</em> mode while the trigger was still down becomes a
 * {@link HoldGate}: firing stops at once, and the continuing 5-tick heartbeats of that same press only refresh the gate. A
 * heartbeat never re-arms a latch from a stopped hold, so a selection whose unit was disabled, removed or tuned to zero can
 * never silently turn a held trigger into a fallback LASER shot. Only a real {@code FIRE_UP} - or a silence longer than
 * {@value #HEARTBEAT_TIMEOUT_TICKS} ticks, which means the release packet was lost - ends the stopped hold; the next
 * {@code true} is then a new action and may fire the current effective mode at its own price. A standalone
 * {@link #tryFire(ServerPlayer)} is never gated, because it is an explicit one-shot request and re-validates the live weapon.
 *
 * <h2>Cooldown</h2>
 * The next allowed shot time is stored per player and per <em>exact</em> rifle stack identity, so releasing and pressing the
 * trigger again, changing the mode, moving the rifle to another slot, reloading or replacing the player instance does not
 * reset it.
 *
 * <h2>Resource transaction</h2>
 * A shot is quoted once ({@link GunShotSpec#forStack}). Both resources of the quote - energy from the real native energy
 * container and the real material of the loaded magazine/canister - are validated with an exact simulation <em>before</em>
 * anything is mutated. The energy is then extracted, the material is committed into the loaded item, and only then is the
 * shot launched. A miss, a refused target or a fully shielded target is still paid. A launch that never happened is rolled
 * back by adding the really extracted energy and material back to the <em>same current</em> containers, never by restoring an
 * old balance; a shot whose effects already began (a beam that radiated or damaged) is never refunded.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class GunActions {

    private static final Logger LOGGER = LoggerFactory.getLogger("MekanismArmory/Gun");

    /**
     * Longest silence of the trigger heartbeat before a latched firing stops, in ticks. The client sends a heartbeat every 5
     * ticks, so this tolerates two lost heartbeats.
     */
    public static final int HEARTBEAT_TIMEOUT_TICKS = 15;

    /**
     * Duration of one reload in ticks.
     */
    public static final int RELOAD_TICKS = 20;

    /**
     * Minimal game-time distance between two failure messages of one player, so a held trigger on an empty weapon cannot flood
     * the network.
     */
    private static final long FAILURE_THROTTLE_TICKS = 10L;

    /**
     * Live firing latch per player instance. An identity map never inherits a latch through an equal entity id.
     */
    private static final Map<ServerPlayer, FiringLatch> LATCHES = new IdentityHashMap<>();

    /**
     * Stopped holds per player instance: a trigger that is still down although its firing was stopped, see {@link HoldGate}.
     */
    private static final Map<ServerPlayer, HoldGate> STOPPED_HOLDS = new IdentityHashMap<>();

    /**
     * Next allowed shot time per player and per exact rifle stack identity.
     */
    private static final Map<ServerPlayer, Map<ItemStack, ShotClock>> COOLDOWNS = new IdentityHashMap<>();

    /**
     * Live reload per player instance.
     */
    private static final Map<ServerPlayer, ReloadSession> RELOADS = new IdentityHashMap<>();

    /**
     * Last game time of a failure message per player, see {@link #FAILURE_THROTTLE_TICKS}.
     */
    private static final Map<ServerPlayer, Long> FAILURE_STAMPS = new IdentityHashMap<>();

    private GunActions() {
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Public API
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Applies one trigger intent of the client.
     *
     * <p>{@code true} is the initial press and every 5-tick heartbeat: it arms or refreshes the latch of this exact player and
     * fires immediately through {@link #tryFire(ServerPlayer)} when this opens a new latch, so the trigger feels instant
     * without ever bypassing the weapon's shot interval. {@code false} is the release and drops the latch.
     *
     * <p>The latch is always (re-)pinned to the current main-hand rifle, the selected mode and the level, so a press after a
     * weapon or mode change never continues the old state. A press that arrives while the same trigger press already lost its
     * latch - because the live weapon, slot, level or effective mode changed - only refreshes that stopped hold and never opens
     * a new latch, so no heartbeat can fire a mode the player did not press for. Unusable presses are dropped silently; the
     * authoritative failure of a real shot is reported by {@link #tryFire(ServerPlayer)}.
     *
     * @param player firing player
     * @param firing {@code true} for a press/heartbeat, {@code false} for the release
     */
    public static void setFiring(ServerPlayer player, boolean firing) {
        if (player == null) {
            return;
        }
        if (!firing) {
            GunNetwork.stopBeam(player);
            //A real release ends the armed latch and a stopped hold, so the next press is a new, fully valid action
            LATCHES.remove(player);
            STOPPED_HOLDS.remove(player);
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            GunNetwork.stopBeam(player);
            LATCHES.remove(player);
            STOPPED_HOLDS.remove(player);
            return;
        }
        long now = serverLevel.getGameTime();
        HoldGate stopped = STOPPED_HOLDS.get(player);
        if (stopped != null) {
            if (stopped.holds(serverLevel, now)) {
                //The trigger was never released: this heartbeat only continues the stopped hold. No latch is opened, so the
                //tick driver cannot fire either, and a fallback mode can never be armed behind the player's back
                stopped.beat(now);
                GunNetwork.stopBeam(player);
                LATCHES.remove(player);
                return;
            }
            //The trigger was silent for longer than the heartbeat tolerance (a lost release): this press is a new action
            STOPPED_HOLDS.remove(player);
        }
        if (!isPlayable(player) || hasMenuOpen(player)) {
            GunNetwork.stopBeam(player);
            LATCHES.remove(player);
            return;
        }
        //The existing latch is captured before the main-hand test, so a transient invalidation of an active hold (the main hand
        //momentarily holds something else, e.g. a hotbar scroll) is recognised as the same still-down press instead of being
        //silently dropped. Dropping it here would let the next rifle heartbeat open a fresh latch and fire a new press.
        FiringLatch existing = LATCHES.get(player);
        ItemStack stack = mainHandRifle(player);
        if (stack == null) {
            GunNetwork.stopBeam(player);
            if (existing != null && now - existing.lastContact <= HEARTBEAT_TIMEOUT_TICKS) {
                //The trigger is still down but the main hand no longer holds a rifle: this is the same press, not a new one.
                //Stop the hold so a later rifle heartbeat cannot become a fresh press before a real release.
                LATCHES.remove(player);
                STOPPED_HOLDS.put(player, new HoldGate(serverLevel, now));
                return;
            }
            LATCHES.remove(player);
            return;
        }
        GunMode mode = GunState.getMode(stack);
        int gunSlot = player.getInventory().selected;
        if (existing != null && existing.matches(serverLevel, stack, gunSlot, mode)) {
            //A heartbeat: only the freshness moves; the next shot stays bound to the weapon's real interval
            existing.beat(now);
            return;
        }
        if (existing != null && now - existing.lastContact <= HEARTBEAT_TIMEOUT_TICKS) {
            GunNetwork.stopBeam(player);
            //The same press is still down but its latch no longer belongs to the live stack, slot, level or effective mode
            //(for example the unit of a RADIATION selection was disabled, removed or tuned to zero, so the effective mode
            //became LASER). The hold is stopped here; only a real release can start a new firing action.
            LATCHES.remove(player);
            STOPPED_HOLDS.put(player, new HoldGate(serverLevel, now));
            return;
        }
        //A new latch (or one belonging to another weapon, slot, mode or level) starts fresh and fires its first shot at once
        LATCHES.put(player, new FiringLatch(serverLevel, stack, gunSlot, mode, now));
        tryFire(player);
    }

    /**
     * Fires exactly one shot of the current main-hand rifle if the complete production validation accepts it.
     *
     * <p>The validation is: live, non-dying, non-spectator player; no open menu (only the plain inventory menu counts as
     * open-free); exact rifle in the main hand; no reload in progress; an available mode; an expired per-weapon shot
     * interval; and, for a real shot, both resources of the quote. A creative player may fire but pays exactly like a survival
     * player. The shot's direction is always the authoritative server eye/look, never a client value.
     *
     * @param player firing player
     *
     * @return {@code true} if the shot was fired (and paid)
     */
    public static boolean tryFire(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel serverLevel)) {
            return false;
        }
        if (!isPlayable(player) || hasMenuOpen(player)) {
            return false;
        }
        ItemStack stack = mainHandRifle(player);
        if (stack == null) {
            return false;
        }
        if (RELOADS.containsKey(player)) {
            sendFailure(player, GunResources.FAILURE_RELOADING);
            return false;
        }
        long now = serverLevel.getGameTime();
        Long next = cooldownFor(player, stack);
        if (next != null && GunCadence.time(now) < next) {
            //Not due yet; an interval miss is part of normal automatic fire and is not reported as a failure
            return false;
        }
        GunMode mode = GunState.getMode(stack);
        GunShotSpec spec = GunShotSpec.forStack(stack, mode);
        if (spec == null) {
            report(player, serverLevel, GunResources.FAILURE_DISABLED);
            return false;
        }
        if (mode == GunMode.RADIATION) {
            ShotClock clock = clockFor(player, stack);
            if (clock != null && now < clock.pulseEnd) {
                // Re-trace each frame, but never repeat a dose or exceed the paid amplifier tier.
                spec = new GunShotSpec(mode, Math.min(clock.paidDamage, spec.damage()), 0, 0, 0, spec.range(), 0, 0, 1);
            }
        }
        return executeShot(player, serverLevel, stack, mode, spec, now);
    }

    /**
     * {@return whether this player currently reloads their rifle}.
     *
     * @param player player to query
     */
    public static boolean isReloading(ServerPlayer player) {
        return player != null && RELOADS.containsKey(player);
    }

    /**
     * {@return the authoritative remaining ticks of the running reload, or {@code 0} without a reload}.
     *
     * @param player player to query
     */
    public static int reloadTicksRemaining(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return 0;
        }
        ReloadSession session = RELOADS.get(player);
        return session == null ? 0 : Math.max(0, (int) (session.deadline - level.getGameTime()));
    }

    /**
     * {@return whether this player currently holds a latched firing}.
     *
     * @param player player to query
     */
    public static boolean isFiring(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return false;
        }
        FiringLatch latch = LATCHES.get(player);
        if (latch == null) {
            return false;
        }
        if (level.getGameTime() - latch.lastContact > HEARTBEAT_TIMEOUT_TICKS) {
            return false;
        }
        if (!isPlayable(player) || hasMenuOpen(player)) {
            return false;
        }
        ItemStack stack = mainHandRifle(player);
        //Query the CURRENT mode of the live weapon, never the mode the latch was armed with, so a mode change stops firing
        GunMode currentMode = stack == null ? null : GunState.getMode(stack);
        return latch.matches(level, stack, player.getInventory().selected, currentMode);
    }

    /**
     * Cancels the firing latch and every reload of this player without any cost or failure message.
     *
     * @param player player to cancel
     */
    public static void cancel(ServerPlayer player) {
        if (player == null) {
            return;
        }
        GunNetwork.stopBeam(player);
        LATCHES.remove(player);
        STOPPED_HOLDS.remove(player);
        if (RELOADS.remove(player) != null) {
            announceReload(player, false, 0);
        }
    }

    /**
     * Cancels the pending reload of the exact rifle the server still validates in this player's main hand, without any cost or
     * failure message.
     *
     * <p>The intent is sent when a local client screen opens (the pause screen and the plain inventory screen do not change the
     * server-side container menu, so {@link #tick(ServerPlayer)} alone cannot see them). It never touches the firing latch, so
     * an ordinary trigger release - which is also a {@code FIRE_UP} - still cannot cancel a reload by itself.
     *
     * <p>The server never trusts the packet with a gun identity. It compares the {@link ReloadSession} it froze at reload start
     * with the live validated main-hand rifle: the exact stack instance, the selected slot and the level must all still be the
     * same. A delayed screen-open intent therefore cannot cancel a reload that belongs to another rifle, another slot or another
     * level; the client connection is ordered and a client cannot send a new {@code RELOAD} while its screen is open, so a
     * later reload of another gun is always sent after the cancel, never before it.
     *
     * @param player player whose pending reload should be cancelled
     */
    public static void cancelReload(ServerPlayer player) {
        if (player == null || !(player.level() instanceof ServerLevel level)) {
            return;
        }
        ReloadSession session = RELOADS.get(player);
        if (session == null) {
            return;
        }
        ItemStack stack = mainHandRifle(player);
        if (stack == null || stack != session.stack || level != session.level
              || player.getInventory().selected != session.gunSlot) {
            //The pending reload no longer belongs to the validated live rifle; a delayed cancel must not touch it
            return;
        }
        RELOADS.remove(player);
        announceReload(player, false, 0);
    }

    /**
     * Starts the reload of the current main-hand rifle.
     *
     * <p>Only the slot of the current mode is reloaded, and the built-in laser has no loaded item and therefore no reload at
     * all. Magazines first refill from matching loose rounds, then choose the fullest preloaded spare (lowest slot on ties),
     * then fill an empty spare before swapping. Chemical modes exchange the fullest compatible canister. Main inventory
     * slots {@code 0..35} and off-hand are eligible; armor is excluded. Selected inputs, gun identity/slot and mode are
     * frozen until completion; unrelated live gun components such as energy may change. Loose rounds cost 16+2n ticks,
     * swaps cost {@value #RELOAD_TICKS}, and fill-then-swap adds both.
     *
     * @param player reloading player
     */
    public static void reload(ServerPlayer player) {
        reload(player, null);
    }

    /** Starts an automatic reload, or constrains the plan to a user-selected magazine capacity. */
    public static void reload(ServerPlayer player, @org.jetbrains.annotations.Nullable GunMagazineVariant selectedMagazine) {
        if (player == null || !(player.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!isPlayable(player) || hasMenuOpen(player)) {
            return;
        }
        ItemStack stack = mainHandRifle(player);
        if (stack == null) {
            return;
        }
        GunMode mode = GunState.getMode(stack);
        if (selectedMagazine != null && GunAmmoType.forMode(mode) == null) {
            return;
        }
        if (mode == GunMode.LASER) {
            //The built-in laser consumes nothing, so there is nothing to reload and nothing to say
            return;
        }
        if (RELOADS.containsKey(player)) {
            sendFailure(player, GunResources.FAILURE_RELOADING);
            return;
        }
        int slot = GunResources.slotFor(mode);
        if (slot < 0) {
            return;
        }
        //Reloading always stops firing, before the candidate is even looked up
        GunNetwork.stopBeam(player);
        LATCHES.remove(player);
        STOPPED_HOLDS.put(player, new HoldGate(serverLevel, serverLevel.getGameTime()));
        if (GunResources.usesMagazine(mode)) {
            ItemStack loaded = GunState.getLoaded(stack, GunState.MAGAZINE);
            MagazineReloadPlan plan = MagazineReloadPlan.quote(player.getInventory(), stack, loaded,
                  new MagazineReloadPlan.Magazine() {
                      public boolean accepts(ItemStack value) { return value.getCount() == 1 && value.getItem() instanceof GunMagazineItem; }
                      public boolean typeMatches(ItemStack value) { return GunMagazineItem.isMagazineFor(value, mode); }
                      public int rounds(ItemStack value) { return GunState.getRounds(value); }
                      public int capacity(ItemStack value) { return ((GunMagazineItem) value.getItem()).capacity(); }
                      public void fill(ItemStack value, int rounds) {
                          GunState.setAmmunition(value, GunAmmoType.forMode(mode), rounds);
                      }
                  }, value -> switch (mode) {
                      case NORMAL -> value.is(ArmoryGunItems.NORMAL_ROUND);
                      case ARMOR_PIERCING -> value.is(ArmoryGunItems.ARMOR_PIERCING_ROUND);
                      case EXPLOSIVE -> value.is(ArmoryGunItems.EXPLOSIVE_ROUND);
                      default -> false;
                  }, 16, 2, RELOAD_TICKS, selectedMagazine == null ? 0 : selectedMagazine.capacity());
            if (plan == null) { sendFailure(player, GunResources.FAILURE_NO_REPLACEMENT); return; }
            if (selectedMagazine == null && GunMagazineItem.isMagazineFor(loaded, mode)
                  && plan.isRedundantSwap(GunState.getRounds(loaded))) return;
            ReloadSession session = new ReloadSession(serverLevel, stack, player.getInventory().selected, mode, slot, plan,
                  serverLevel.getGameTime() + plan.duration());
            session.replacementCapacity = GunState.maxRounds(plan.replacement());
            RELOADS.put(player, session);
            announceReload(player, true, plan.duration());
            ArmorySounds.play(player, ArmorySounds.RIFLE_MAG_OUT, .51F);
            return;
        }
        Candidate candidate = findCandidate(player.getInventory(), mode);
        var stock = PackStock.of(PackSupply.active(player.getInventory()));
        int chosen = -1, most = candidate == null ? 0 : candidate.remaining;
        for (int i = 0; i < stock.size(); i++) {
            ItemStack can = stock.get(i);
            if (can.getItem() instanceof GunCanisterItem tank && tank.acceptedChemical() == requiredChemical(mode)) {
                int amount = storedChemicalOf(can, tank.acceptedChemical());
                if (amount > most) { chosen = i; most = amount; }
            }
        }
        if (chosen >= 0) {
            var plan = MagazineReloadPlan.packedSwap(player.getInventory(), stack, GunState.getLoaded(stack, slot), chosen, RELOAD_TICKS);
            RELOADS.put(player, new ReloadSession(serverLevel, stack, player.getInventory().selected, mode, slot, plan,
                  serverLevel.getGameTime() + RELOAD_TICKS));
            announceReload(player, true, RELOAD_TICKS);
            ArmorySounds.play(player, ArmorySounds.RIFLE_VENT, .48F);
            return;
        }
        if (candidate == null) {
            sendFailure(player, GunResources.FAILURE_NO_REPLACEMENT);
            return;
        }
        //An empty old loaded slot is valid: a fresh rifle is loaded and the candidate slot receives the empty old content
        ItemStack oldLoaded = GunState.getLoaded(stack, slot);
        int selected = player.getInventory().selected;
        ReloadSession session = new ReloadSession(serverLevel, stack, selected, mode, slot, candidate.reference,
              candidate.content, candidate.inventorySlot, oldLoaded, serverLevel.getGameTime() + RELOAD_TICKS);
        RELOADS.put(player, session);
        announceReload(player, true, RELOAD_TICKS);
        ArmorySounds.play(player, ArmorySounds.RIFLE_VENT, .48F);
    }

    /**
     * The single per-tick production driver: re-validates the latch and the reload of this player and fires every due shot.
     *
     * @param player ticking player
     */
    public static void tick(ServerPlayer player) {
        if (player == null) {
            return;
        }
        if (!(player.level() instanceof ServerLevel serverLevel)) {
            LATCHES.remove(player);
            return;
        }
        long now = serverLevel.getGameTime();
        FiringLatch latch = LATCHES.get(player);
        if (latch != null) {
            ItemStack live = mainHandRifle(player);
            GunMode liveMode = live == null ? null : GunState.getMode(live);
            if (now - latch.lastContact > HEARTBEAT_TIMEOUT_TICKS) {
                //The trigger was released without a FIRE_UP (lost packet, focus loss): the latch times out
                LATCHES.remove(player);
            } else if (!isPlayable(player) || hasMenuOpen(player)) {
                LATCHES.remove(player);
            } else if (!latch.matches(serverLevel, live, player.getInventory().selected, liveMode)) {
                //Mode, slot, stack identity or level changed: the latch no longer belongs to the live weapon. The trigger is
                //still down, so the hold is stopped instead of being re-armed: the next heartbeat must not open a new latch
                //(for example a silent fallback to LASER) until the trigger really goes up
                LATCHES.remove(player);
                STOPPED_HOLDS.put(player, new HoldGate(serverLevel, now));
            }
        }
        HoldGate stopped = STOPPED_HOLDS.get(player);
        if (stopped != null && !stopped.holds(serverLevel, now)) {
            //The press was silent for longer than the heartbeat tolerance: the stopped hold is over, a later press is new
            STOPPED_HOLDS.remove(player);
        }
        ReloadSession session = RELOADS.get(player);
        if (session != null) {
            if (!session.stillValid(player, serverLevel)) {
                //Mode, slot, stack, level, menu, death or logout changed mid reload: the swap is canceled and costs nothing
                RELOADS.remove(player);
                announceReload(player, false, 0);
            } else if (now >= session.deadline) {
                RELOADS.remove(player);
                //A completed swap and a swap that lost its freeze both end the reload state; only a real swap changes items
                if (completeReload(player, session)) {
                    ArmorySounds.play(player, GunResources.usesCanister(session.mode) ? ArmorySounds.RIFLE_SEAL : ArmorySounds.RIFLE_MAG_IN, .56F);
                }
                announceReload(player, false, 0);
            } else {
                tickReloadAnnouncement(player, session, now);
            }
        }
        if (LATCHES.containsKey(player) && !RELOADS.containsKey(player)) {
            //The armed latch fires whatever became due; the shot interval itself is enforced inside tryFire
            tryFire(player);
        }
        GunNetwork.tickBeam(player);
    }

    /**
     * Reports the progress of a running reload once per tick change, so the client HUD and the observer animation get the
     * authoritative countdown without a packet per tick when nothing changed.
     */
    private static void tickReloadAnnouncement(ServerPlayer player, ReloadSession session, long now) {
        int remaining = Math.max(0, (int) (session.deadline - now));
        if (remaining != session.lastAnnounced) {
            session.lastAnnounced = remaining;
            announceReload(player, remaining > 0, remaining);
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Shot transaction
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Prices, pays and launches exactly one shot.
     *
     * <p>The order is fixed: both exact simulations, the energy extraction, the material commit, the launch. A refused
     * simulation leaves both resources untouched. A partial extraction is returned immediately to the same container. A launch
     * that never happened is rolled back with the amounts that were really taken, written into the current containers of the
     * live stack, and never sets a cooldown. A launched shot is final even if a later step of the launch throws, because its
     * effects already began.
     *
     * <p>A material resource of {@code null} is valid for a shot whose material cost is zero (the built-in laser): the shot
     * still requires and charges its energy and is fired through the real beam path. A missing material for a shot that does
     * cost material is a hard failure before any mutation.
     */
    private static boolean executeShot(ServerPlayer player, ServerLevel level, ItemStack stack, GunMode mode, GunShotSpec spec,
          long now) {
        Resource material = spec.materialCost() == 0 ? null : Resource.resolve(stack, mode);
        IEnergyContainer energy = StorageUtils.getEnergyContainer(stack, 0);
        //A null material is only acceptable when the shot costs no material at all; a material mode without its loaded item is
        //a real failure
        if (material == null && spec.materialCost() > 0) {
            report(player, level, GunResources.missingResourceFailure(mode));
            return false;
        }
        if (spec.energyCost() > 0L && energy == null) {
            report(player, level, GunResources.FAILURE_NO_ENERGY);
            return false;
        }
        //Both resources are validated with an exact simulation before any mutation: the energy is simulated on the native
        //container and the material through its exact extraction simulation (a chemical handler is really asked, not merely
        //inspected), so no energy is ever taken for a material that turns out to be undeliverable
        if (spec.energyCost() > 0L && energy.extract(spec.energyCost(), Action.SIMULATE, AutomationType.MANUAL)
              != spec.energyCost()) {
            report(player, level, GunResources.FAILURE_NO_ENERGY);
            return false;
        }
        if (material != null && !material.canPay(spec.materialCost())) {
            report(player, level, material.failureKey());
            return false;
        }
        //The projectile is configured before the payment, so a configuration failure cannot cost anything; it is added to the
        //level only after the payment succeeded
        try (var omegaShot = dev.likeazusa2.mekanismarmory.common.omega.ability.OmegaAbilities.beforeShot(player, stack)) {
        GunProjectile projectile = null;
        if (needsProjectile(mode)) {
            try {
                projectile = GunProjectile.create(level, player, mode, spec.damage(), spec.penetration(), spec.blastRadius(),
                      spec.corrosion(), spec.range());
            } catch (RuntimeException exception) {
                LOGGER.warn("Meka-Rifle projectile could not be created for {}", player.getName().getString(), exception);
                report(player, level, GunResources.FAILURE_DISABLED);
                return false;
            }
        }
        long chargedEnergy = 0L;
        if (spec.energyCost() > 0L) {
            long extracted = energy.extract(spec.energyCost(), Action.EXECUTE, AutomationType.MANUAL);
            if (extracted != spec.energyCost()) {
                if (extracted > 0L) {
                    //Return only the amount that was really extracted to the CURRENT native container, never to the captured
                    //reference and never a balance snapshot, so a concurrent recharge or spend is preserved
                    IEnergyContainer current = StorageUtils.getEnergyContainer(stack, 0);
                    if (current != null) {
                        grantEnergy(current, extracted);
                    }
                }
                report(player, level, GunResources.FAILURE_NO_ENERGY);
                return false;
            }
            chargedEnergy = extracted;
        }
        Resource.Debit debit = null;
        if (material != null) {
            debit = material.take(spec.materialCost());
            if (debit == null || debit.amount() != spec.materialCost()) {
                //A committed material that cannot deliver the whole amount is returned; a partial energy charge is returned too
                if (debit != null && debit.amount() > 0) {
                    material.refund(stack, debit.amount());
                }
                if (chargedEnergy > 0L) {
                    IEnergyContainer current = StorageUtils.getEnergyContainer(stack, 0);
                    if (current != null) {
                        grantEnergy(current, chargedEnergy);
                    }
                }
                report(player, level, material.failureKey());
                return false;
            }
        }
        //The shot is paid from here on. The cooldown is only set once the launch really started; a launch that never happened
        //is rolled back and must not consume the shot interval
        LaunchState state = new LaunchState();
        ShotEndpoints endpoints;
        try {
            endpoints = launch(player, level, projectile, spec, state);
        } catch (RuntimeException | Error throwable) {
            if (projectile != null && projectile.isAddedToLevel()) {
                //The level may have joined the entity and then thrown before launch() could mark the shot started. Observe the
                //final public join state of the live projectile and mark it started before the refund decision, so a really
                //spawned projectile is never refunded; a projectile that never joined stays refundable.
                state.started = true;
            }
            if (!state.started) {
                //Neither a beam effect was entered nor a projectile really joined the world: the shot never happened
                rollback(stack, material, debit, chargedEnergy);
                LOGGER.warn("Meka-Rifle shot was rolled back for {}", player.getName().getString(), throwable);
                return false;
            }
            //A beam that was entered or a projectile that joined the level may already have reached its target: the shot stays paid
            LOGGER.warn("Meka-Rifle shot failed after its effects began for {}", player.getName().getString(), throwable);
            PackSupply.shot(player, stack, mode);
            dev.likeazusa2.mekanismarmory.common.omega.ability.OmegaAbilities.afterSuccessfulShot(player, stack,
                  dev.likeazusa2.mekanismarmory.common.network.OmegaAbilityFeedbackPayload.rifleShot(state.shotId), !mode.isBeam());
            commitClock(player, stack, now, spec);
            return true;
        }
        commitClock(player, stack, now, spec);
        PackSupply.shot(player, stack, mode);
        dev.likeazusa2.mekanismarmory.common.omega.ability.OmegaAbilities.afterSuccessfulShot(player, stack,
              dev.likeazusa2.mekanismarmory.common.network.OmegaAbilityFeedbackPayload.rifleShot(state.shotId), !mode.isBeam());
        FiringLatch latch = LATCHES.get(player);
        if (latch != null) latch.warned = false;
        announceShot(player, mode, endpoints, state.shotId, spec.range());
        if (state.beamImpact != null) {
            try {
                GunImpact.send(level, state.shotId, player.getUUID(), mode, state.beamImpact.hit(),
                      endpoints.to().subtract(endpoints.from()).normalize(), state.beamImpact.accepted(), 0);
            } catch (RuntimeException exception) {
                LOGGER.warn("Meka-Rifle impact announcement failed", exception);
            }
        }
        return true;
        }
    }

    /**
     * Records whether a shot really started its effect: once a beam resolver was entered or a projectile really became an
     * entity of the level, the shot is never refunded and its cooldown applies.
     */
    private static final class LaunchState {

        private boolean started;
        private final long shotId = GunNetwork.nextShotId();
        @Nullable private GunDamage.BeamImpact beamImpact;
    }

    /**
     * Launches a paid shot of one mode and returns the authoritative endpoints of its effect.
     *
     * <p>For the two beam modes the damage resolver is the actual launch: the material and energy that were already taken are
     * its beginning, so an exception after it has been entered never refunds the shot. For a projectile mode the shot only
     * starts once the level really accepted the entity.
     */
    private static ShotEndpoints launch(ServerPlayer player, ServerLevel level, @Nullable GunProjectile projectile,
          GunShotSpec spec, LaunchState state) {
        return switch (spec.mode()) {
            case LASER -> {
                WeaponMuzzle.Launch launch = WeaponMuzzle.resolve(player, WeaponMuzzle.Kind.RIFLE, spec.range());
                Vec3 from = launch.origin();
                //Entering the native laser resolver is the point of no return for this shot
                state.started = true;
                Vec3 to = GunDamage.fireLaser(player, from, launch.direction(), spec.damage(), spec.range(), impact -> state.beamImpact = impact);
                yield new ShotEndpoints(from, to == null ? from : to);
            }
            case RADIATION -> {
                WeaponMuzzle.Launch launch = WeaponMuzzle.resolve(player, WeaponMuzzle.Kind.RIFLE, spec.range());
                Vec3 from = launch.origin();
                //Dose and optional laser-amplifier damage are carried by the quote itself, so the beam never re-reads modules after payment
                state.started = true;
                Vec3 to = GunDamage.fireRadiation(player, from, launch.direction(), radiationDose(spec), spec.damage(), spec.range(),
                      impact -> state.beamImpact = impact);
                yield new ShotEndpoints(from, to == null ? from : to);
            }
            case ACID -> {
                WeaponMuzzle.Launch muzzle = WeaponMuzzle.resolve(player, WeaponMuzzle.Kind.RIFLE, spec.range());
                Vec3 from = muzzle.origin();
                Vec3 end = GunCollision.traceBlocks(level, from, from.add(muzzle.direction().scale(spec.range()))).getLocation();
                if (!GunAcidStream.emit(player, spec, from, muzzle.direction(), state.shotId)) {
                    throw new IllegalStateException("the acid volume was not accepted by the level");
                }
                state.started = true;
                yield new ShotEndpoints(from, end, muzzle.direction().scale(GunAcidStream.FRONT_SPEED), -1);
            }
            case NORMAL, ARMOR_PIERCING, EXPLOSIVE -> {
                if (projectile != null) projectile.setShotId(state.shotId);
                if (projectile == null || !level.addFreshEntity(projectile)) {
                    throw new IllegalStateException("the projectile was not accepted by the level");
                }
                //Marked only after the level really accepted the entity, so a throw before this point is still refundable
                state.started = true;
                Vec3 from = projectile.position();
                yield new ShotEndpoints(from, projectileEndpoint(level, player, projectile, spec.range()),
                      projectile.getDeltaMovement(), projectile.getId());
            }
        };
    }

    /**
     * {@return the authoritative, wall-clipped end point of a projectile shot}.
     *
     * <p>The round really travels with its own swept motion and gravity, so the announced end point is derived from the
     * initial muzzle segment along the round's own velocity, clipped by the production {@link GunCollision#trace} to the
     * nearest wall or entity. The client never supplies an aim point; the server computes this from the round it just spawned.
     *
     * <p>The hit location is authoritative for both a HIT and a MISS: {@link GunCollision#trace} deliberately reports a miss at
     * the real truncated end of the swept segment when it reaches unloaded terrain, and that clipped boundary is a legitimate
     * end point that must not be replaced by the untruncated {@code to}.
     */
    private static Vec3 projectileEndpoint(ServerLevel level, ServerPlayer player, GunProjectile projectile, double range) {
        Vec3 from = projectile.position();
        Vec3 velocity = projectile.getDeltaMovement();
        if (velocity.lengthSqr() < 1.0E-6D) {
            return from;
        }
        Vec3 to = from.add(velocity.normalize().scale(Math.max(0.0D, range)));
        var hit = GunCollision.trace(level, from, to, player, GunCollision.DEFAULT_INFLATION);
        //Both a HIT and a MISS carry the authoritative end point: a MISS is reported at the real (possibly unloaded-truncated)
        //end of the swept segment, so it must be respected instead of discarding it for the original 'to'
        return hit.getLocation();
    }

    /**
     * Rolls back a paid shot that was never launched: the really extracted energy and the really committed material are
     * returned to the <em>current</em> containers of the live rifle stack.
     *
     * <p>Nothing here restores a snapshot: the energy is added on top of whatever the container holds now and the material is
     * committed back through the current loaded item, so a concurrent recharge, spend, refill or stack replacement is
     * preserved instead of being reverted.
     */
    private static void rollback(ItemStack stack, @Nullable Resource material, @Nullable Resource.Debit debit,
          long chargedEnergy) {
        if (chargedEnergy > 0L) {
            IEnergyContainer current = StorageUtils.getEnergyContainer(stack, 0);
            if (current != null) {
                grantEnergy(current, chargedEnergy);
            }
        }
        if (material != null && debit != null && debit.amount() > 0) {
            material.refund(stack, debit.amount());
        }
    }

    /**
     * Adds energy to the live container, capped at its own capacity.
     */
    private static void grantEnergy(IEnergyContainer container, long amount) {
        if (amount <= 0L) {
            return;
        }
        long current = container.getEnergy();
        long max = container.getMaxEnergy();
        if (max > 0L && current >= max) {
            return;
        }
        long target = max <= 0L ? current + amount : Math.min(max, current + amount);
        if (target > current) {
            container.setEnergy(target);
        }
    }

    /**
     * {@return the dose in mSv of a radiation quote}.
     *
     * <p>The radiation dose is not read from the damage field because laser-amplifier damage occupies that field. It is derived
     * from the snapshotted material cost of the quote: one mB of spent nuclear waste pays for exactly 10 mSv, so
     * {@code dose = materialCost * 10}. The module is never re-read after the payment, so a dose change mid-flight cannot
     * change an already paid shot.
     */
    private static int radiationDose(GunShotSpec spec) {
        return Math.max(0, spec.materialCost() * RadiationProjectionUnit.MILLISIEVERTS_PER_CHARGE_STEP);
    }

    /**
     * {@return whether this mode is fired through a real projectile entity}.
     */
    private static boolean needsProjectile(GunMode mode) {
        return mode == GunMode.NORMAL || mode == GunMode.ARMOR_PIERCING || mode == GunMode.EXPLOSIVE;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Reload transaction
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * {@return the compatible replacement with the most remaining material, ties resolved by the lowest native inventory
     * slot, or {@code null} when no scanned slot holds a usable replacement}.
     *
     * <p>The scanned slots are the native main inventory (hotbar plus backpack, slots {@code 0..35}) plus the native off-hand
     * slot ({@value Inventory#SLOT_OFFHAND}, i.e. {@code 40}); the four native armor slots ({@code 36..39}) are never scanned,
     * so a magazine or canister worn as armor is never consumed by a reload while one held off-hand can be. The scan runs in
     * ascending native slot order, so the strict {@code remaining >} comparison keeps the lower native slot on a tie. The
     * candidate keeps both the live stack reference (for identity) and an immutable copy of its content (for a value
     * comparison).
     */
    @Nullable
    private static Candidate findCandidate(Inventory inventory, GunMode mode) {
        Candidate best = null;
        int size = inventory.getContainerSize();
        for (int index = 0; index < size; index++) {
            if (isArmorSlot(index)) {
                //The native armor slots never hold a reload replacement: they are excluded from the scan entirely
                continue;
            }
            ItemStack stack = inventory.getItem(index);
            if (stack.isEmpty() || stack.getCount() != 1) {
                continue;
            }
            int remaining;
            if (GunResources.usesMagazine(mode)) {
                if (!(stack.getItem() instanceof GunMagazineItem magazine) || !GunMagazineItem.isMagazineFor(stack, mode)) {
                    continue;
                }
                remaining = GunState.getRounds(stack);
            } else {
                if (!(stack.getItem() instanceof GunCanisterItem canister)) {
                    continue;
                }
                Holder<Chemical> required = requiredChemical(mode);
                if (required == null || canister.kind().chemical() != required) {
                    continue;
                }
                long stored = storedChemicalOf(stack, required);
                if (stored > Integer.MAX_VALUE) {
                    stored = Integer.MAX_VALUE;
                }
                remaining = (int) stored;
            }
            if (remaining <= 0) {
                continue;
            }
            if (best == null || remaining > best.remaining) {
                //Strictly greater: an equal amount keeps the lower native slot, because the scan runs in ascending slot order
                best = new Candidate(index, stack, stack.copy(), remaining);
            }
        }
        return best;
    }

    /**
     * {@return whether this native inventory slot is one of the four armor slots, which are never reload candidates}.
     *
     * <p>The native player inventory lays out {@code 0..35} as the main inventory (hotbar plus backpack), {@code 36..39} as
     * the four armor slots and {@value Inventory#SLOT_OFFHAND} as the off-hand slot. Only the armor range is excluded here; the
     * off-hand slot is a valid reload candidate.
     */
    private static boolean isArmorSlot(int slot) {
        return slot >= Inventory.INVENTORY_SIZE && slot < Inventory.SLOT_OFFHAND;
    }

    /**
     * Completes a reload whose freeze survived: revalidates everything, then swaps the frozen candidate into the rifle and the
     * old loaded item into the candidate's own inventory slot.
     *
     * <p>Both writes go through the live stack objects, so a full inventory (every slot occupied) and an empty old loaded item
     * are handled without shrinking, dropping or duplicating anything: the candidate slot receives exactly the old loaded
     * item and the rifle receives exactly the frozen candidate content. A shot in flight is not affected, because a shot only
     * uses the quote and the material it already took.
     *
     * @return whether the swap was committed
     */
    private static boolean completeReload(ServerPlayer player, ReloadSession session) {
        //Revalidate the exact same freeze path as the per-tick check: identity, both contents, gun slot, mode, liveness
        if (!session.stillValid(player, session.level)) {
            return false;
        }
        if (session.plan != null) {
            session.plan.commit(player.getInventory(), magazine -> GunState.setLoaded(session.stack, session.slot, magazine));
            player.containerMenu.broadcastChanges();
            return true;
        }
        ItemStack candidateLive = player.getInventory().getItem(session.candidateSlot);
        if (candidateLive != session.candidateReference || !ItemStack.matches(candidateLive, session.candidateContent)) {
            return false;
        }
        if (!ItemStack.matches(GunState.getLoaded(session.stack, session.slot), session.oldContent)) {
            return false;
        }
        //The frozen candidate content is committed as it was frozen, so a magazine that was partially used between the freeze
        //and the commit cannot silently change the result of a finished reload
        GunState.setLoaded(session.stack, session.slot, session.candidateContent);
        //The old content goes back into the exact slot the candidate came from; an empty old content clears that slot, which is
        //exactly the fresh-load case (the candidate slot is emptied and the rifle receives the loaded item)
        player.getInventory().setItem(session.candidateSlot, session.oldContent.isEmpty() ? ItemStack.EMPTY : session.oldContent);
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
        return true;
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Native events
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * Drives the latch and the reload of every server player once per tick.
     *
     * @param event native player tick event
     */
    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player && !player.level().isClientSide()) {
            tick(player);
        }
    }

    /**
     * Drops the firing, the reload, the cooldown and the failure throttle of a player that left the server.
     *
     * @param event native logout event
     */
    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            forget(player);
        }
    }

    /**
     * Drops the firing and the reload of a player that changed dimension: the pinned level is gone.
     *
     * @param event native dimension change event
     */
    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player);
        }
    }

    /**
     * Drops the firing and the reload of a player whose entity was replaced by a respawn.
     *
     * @param event native respawn event
     */
    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            forget(player);
        }
    }

    /**
     * Stops the firing and the reload of a player that died.
     *
     * @param event native death event
     */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            cancel(player);
        }
    }

    /**
     * Drops every state that belongs to a level that unloads.
     *
     * @param event native level unload event
     */
    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        GunNetwork.clearBeams(level);
        LATCHES.entrySet().removeIf(entry -> entry.getValue().level == level);
        STOPPED_HOLDS.entrySet().removeIf(entry -> entry.getValue().level == level);
        List<ServerPlayer> reloading = new ArrayList<>();
        Iterator<Map.Entry<ServerPlayer, ReloadSession>> entries = RELOADS.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<ServerPlayer, ReloadSession> entry = entries.next();
            if (entry.getValue().level == level) {
                reloading.add(entry.getKey());
                entries.remove();
            }
        }
        for (ServerPlayer player : reloading) {
            announceReload(player, false, 0);
        }
        COOLDOWNS.entrySet().removeIf(entry -> entry.getKey().level() == level);
        FAILURE_STAMPS.entrySet().removeIf(entry -> entry.getKey().level() == level);
    }

    /**
     * Drops every state of a server that is going to stop.
     *
     * @param event native server stopping event
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        GunNetwork.clearBeams();
        LATCHES.clear();
        STOPPED_HOLDS.clear();
        RELOADS.clear();
        COOLDOWNS.clear();
        FAILURE_STAMPS.clear();
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Cooldown bookkeeping
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * {@return the seventeenth-tick timestamp of the next allowed shot of this exact rifle, or {@code null} when it has never fired}.
     */
    @Nullable
    private static Long cooldownFor(ServerPlayer player, ItemStack stack) {
        ShotClock clock = clockFor(player, stack);
        return clock == null ? null : clock.next;
    }

    private static final class ShotClock {
        long next;
        long pulseEnd;
        float paidDamage;
    }

    @Nullable
    private static ShotClock clockFor(ServerPlayer player, ItemStack stack) {
        var perGun = COOLDOWNS.get(player);
        return perGun == null ? null : perGun.get(stack);
    }

    /**
     * Stores the next allowed shot time of this exact rifle. The entry survives a release, a mode change, a slot change, a
     * reload and a session replacement, because the key is the stack identity and the value is an exact seventeenth-tick deadline.
     */
    private static void commitClock(ServerPlayer player, ItemStack stack, long now, GunShotSpec spec) {
        long next = GunCadence.afterShot(GunCadence.time(now), cooldownFor(player, stack), spec.intervalUnits());
        ShotClock clock = COOLDOWNS.computeIfAbsent(player, ignored -> new IdentityHashMap<>())
              .computeIfAbsent(stack, ignored -> new ShotClock());
        clock.next = next;
        if (spec.mode() == GunMode.RADIATION && spec.materialCost() > 0) {
            clock.pulseEnd = now + RadiationProjectionUnit.PULSE_TICKS;
            clock.paidDamage = spec.damage();
        }
    }

    /**
     * Forgets every state of one player instance, without sending anything: the player is gone.
     */
    private static void forget(ServerPlayer player) {
        GunNetwork.stopBeam(player);
        LATCHES.remove(player);
        STOPPED_HOLDS.remove(player);
        RELOADS.remove(player);
        COOLDOWNS.remove(player);
        FAILURE_STAMPS.remove(player);
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * {@return the exact main-hand rifle stack of this player, or {@code null} when the main hand holds something else}.
     */
    @Nullable
    private static ItemStack mainHandRifle(ServerPlayer player) {
        ItemStack stack = player.getMainHandItem();
        return !stack.isEmpty() && stack.getItem() instanceof MekaRifleItem ? stack : null;
    }

    /**
     * {@return whether this player may fire at all: alive, not dying, not a spectator and not removed}.
     *
     * <p>A creative player passes on purpose: they may fire, but every shot still pays exactly like a survival shot. Spectator
     * and dead players never fire.
     */
    private static boolean isPlayable(Player player) {
        return !player.isRemoved() && player.isAlive() && !player.isDeadOrDying() && !player.isSpectator();
    }

    /**
     * {@return whether a GUI is open. Only the plain inventory menu counts as "no GUI"; every other screen stops firing}.
     */
    private static boolean hasMenuOpen(Player player) {
        return player.containerMenu != null && !(player.containerMenu instanceof InventoryMenu);
    }

    /**
     * {@return the exact chemical a canister mode needs, or {@code null} for a mode that uses no canister}.
     */
    @Nullable
    private static Holder<Chemical> requiredChemical(GunMode mode) {
        return switch (mode) {
            case RADIATION -> MekanismChemicals.SPENT_NUCLEAR_WASTE;
            case ACID -> MekanismChemicals.SULFURIC_ACID;
            default -> null;
        };
    }

    /**
     * {@return the amount of the exact chemical stored in this item, read through its native chemical handler}.
     */
    private static int storedChemicalOf(ItemStack stack, Holder<Chemical> required) {
        IChemicalHandler handler = chemicalHandler(stack);
        return handler == null ? 0 : storedChemicalOf(handler, required);
    }

    /**
     * {@return the amount of the exact chemical stored in this handler}.
     */
    private static int storedChemicalOf(IChemicalHandler handler, Holder<Chemical> required) {
        long total = 0L;
        for (int tank = 0; tank < handler.getChemicalTanks(); tank++) {
            ChemicalStack stored = handler.getChemicalInTank(tank);
            if (!stored.isEmpty() && stored.is(required)) {
                total += stored.getAmount();
                if (total > Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                }
            }
        }
        return (int) total;
    }

    /**
     * {@return whether the handler really delivers the whole requested amount of the exact chemical, simulated only}.
     */
    private static boolean hasExactSimulation(IChemicalHandler handler, Holder<Chemical> required, int requested) {
        ChemicalStack simulated = extractExact(handler, required, requested, Action.SIMULATE);
        return !simulated.isEmpty() && simulated.is(required) && simulated.getAmount() == requested;
    }

    /**
     * Extracts exactly the requested amount of the exact chemical from the handler.
     *
     * <p>A handler that holds another chemical is never asked to give this one: the exact type is checked on every tank
     * before that tank is asked, so a wrong canister can never be drained into a right-looking shot.
     */
    private static ChemicalStack chemicalHandlerExtract(IChemicalHandler handler, Holder<Chemical> required, int requested) {
        return extractExact(handler, required, requested, Action.EXECUTE);
    }

    /**
     * Asks the handler to extract the requested amount of the exact chemical in the given action and returns what the handler
     * really reports as delivered.
     *
     * <p>The same native extraction loop serves both {@link Action#SIMULATE} and {@link Action#EXECUTE}: each correct tank is
     * asked for the still-remaining amount, the returned stack is verified to be the exact type with a positive amount, and
     * only that delivered amount is summed once per distinct tank. A simulation therefore reflects exactly what a real
     * extraction would deliver instead of being inferred from the stored amount.
     */
    private static ChemicalStack extractExact(IChemicalHandler handler, Holder<Chemical> required, int requested, Action action) {
        if (requested <= 0 || required == null) {
            return ChemicalStack.EMPTY;
        }
        //A canister may spread its content over several tanks; only tanks of the exact type contribute. The handler itself is
        //really asked to extract from each correct tank in the requested action (SIMULATE or EXECUTE), and only the amount it
        //actually reports as delivered is summed, once per distinct tank. Nothing is ever invented from the stored amount, so
        //a simulation reflects exactly what a real extraction would deliver.
        long remaining = requested;
        Holder<Chemical> type = required;
        for (int tank = 0; tank < handler.getChemicalTanks() && remaining > 0L; tank++) {
            ChemicalStack stored = handler.getChemicalInTank(tank);
            if (stored.isEmpty() || !stored.is(type)) {
                continue;
            }
            ChemicalStack extracted = handler.extractChemical(tank, remaining, action);
            if (extracted != null && !extracted.isEmpty() && extracted.is(type) && extracted.getAmount() > 0L) {
                remaining -= Math.min(remaining, extracted.getAmount());
            }
        }
        long taken = requested - remaining;
        return taken <= 0L ? ChemicalStack.EMPTY : new ChemicalStack(type, taken);
    }

    /**
     * {@return the native chemical handler of this item: its registered capability, or the container handler of its stored
     * data}.
     */
    @Nullable
    private static IChemicalHandler chemicalHandler(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        IChemicalHandler handler = Capabilities.CHEMICAL.getCapability(stack);
        return handler == null ? ContainerType.CHEMICAL.createHandlerIfData(stack) : handler;
    }

    /**
     * Sends the visual announcement of one accepted shot. A presentation failure never affects the paid shot.
     */
    private static void announceShot(ServerPlayer player, GunMode mode, ShotEndpoints endpoints, long shotId, double range) {
        try {
            GunNetwork.sendShot(player, mode, endpoints.from(), endpoints.to(), shotId, endpoints.velocity(), range, endpoints.projectileId());
        } catch (Throwable throwable) {
            LOGGER.warn("Meka-Rifle shot announcement failed for {}", player.getName().getString(), throwable);
        }
    }

    /**
     * Sends the authoritative reload state of one player. A presentation failure never affects the reload itself.
     */
    private static void announceReload(ServerPlayer player, boolean reloading, int remainingTicks) {
        try {
            ReloadSession session = RELOADS.get(player);
            if (session != null && session.plan != null) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayersTrackingEntityAndSelf(player,
                      new dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload(player.getId(), player.getUUID(),
                            reloading, remainingTicks, dev.likeazusa2.mekanismarmory.common.network.GunReloadPayload.NO_FAILURE,
                            session.plan.duration(), session.plan.kind(), session.plan.plannedRounds(), session.mode, session.replacementCapacity));
                return;
            }
            GunNetwork.sendReload(player, reloading, remainingTicks, session == null ? 0
                  : session.plan == null ? RELOAD_TICKS : session.plan.duration(), session == null ? LoadingKind.NONE
                  : session.plan == null ? LoadingKind.SWAP : session.plan.kind(),
                  session == null || session.plan == null ? 0 : session.plan.plannedRounds(), session == null ? GunMode.LASER : session.mode);
        } catch (Throwable throwable) {
            LOGGER.warn("Meka-Rifle reload announcement failed for {}", player.getName().getString(), throwable);
        }
    }

    /**
     * Sends one throttled authoritative failure, so a held trigger on an empty weapon cannot flood the network.
     */
    private static void report(ServerPlayer player, ServerLevel level, String key) {
        long now = level.getGameTime();
        Long last = FAILURE_STAMPS.get(player);
        if (last != null && now - last < FAILURE_THROTTLE_TICKS && now >= last) {
            return;
        }
        FAILURE_STAMPS.put(player, now);
        sendFailure(player, key);
        var warning = switch (key) {
            case GunResources.FAILURE_NO_ENERGY -> ArmorySounds.WEAPON_POWER_LOW;
            case GunResources.FAILURE_NO_AMMO -> ArmorySounds.WEAPON_EMPTY;
            case GunResources.FAILURE_NO_CANISTER -> ArmorySounds.WEAPON_EMPTY_CANISTER;
            default -> null;
        };
        FiringLatch latch = LATCHES.get(player);
        if (warning != null && (latch == null || !latch.warned)) {
            if (latch != null) latch.warned = true;
            ArmorySounds.warning(player, warning);
        }
    }

    /**
     * Sends one authoritative failure without throttling (used for explicit state rejections such as an active reload).
     */
    private static void sendFailure(ServerPlayer player, String key) {
        try {
            GunNetwork.sendFailure(player, key);
        } catch (Throwable throwable) {
            LOGGER.warn("Meka-Rifle failure message failed for {}", player.getName().getString(), throwable);
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // State records
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * One armed trigger latch: the pinned level, the exact rifle stack, the selected inventory slot it was armed in, the mode
     * it belongs to and the game time of the last heartbeat.
     */
    private static final class FiringLatch {

        private final ServerLevel level;
        private final ItemStack stack;
        private final int gunSlot;
        private final GunMode mode;
        private long lastContact;
        private boolean warned;

        private FiringLatch(ServerLevel level, ItemStack stack, int gunSlot, GunMode mode, long lastContact) {
            this.level = level;
            this.stack = stack;
            this.gunSlot = gunSlot;
            this.mode = mode;
            this.lastContact = lastContact;
        }

        private void beat(long now) {
            lastContact = Math.max(lastContact, now);
        }

        /**
         * {@return whether this latch belongs to the given live state, including the exact selected slot}.
         */
        private boolean matches(@Nullable ServerLevel level, @Nullable ItemStack stack, int gunSlot, @Nullable GunMode mode) {
            return level != null && stack != null && mode != null
                  && this.level == level && this.stack == stack && this.gunSlot == gunSlot && this.mode == mode;
        }
    }

    /**
     * One stopped but still held trigger: the level of its last heartbeat and the game time of that contact.
     *
     * <p>A gate deliberately holds no rifle, slot or mode, and it is never consulted by {@link #tick(ServerPlayer)} or by
     * {@link #tryFire(ServerPlayer)}. It only remembers that the trigger of this player was already down when its firing was
     * stopped, so a continuing {@code true} heartbeat is treated as the same, ended press instead of a new firing action.
     */
    private static final class HoldGate {

        private final ServerLevel level;
        private long lastContact;

        private HoldGate(ServerLevel level, long lastContact) {
            this.level = level;
            this.lastContact = lastContact;
        }

        private void beat(long now) {
            lastContact = Math.max(lastContact, now);
        }

        /**
         * {@return whether this is still the continued press of this level within the heartbeat tolerance}.
         */
        private boolean holds(@Nullable ServerLevel level, long now) {
            return level != null && this.level == level && now - lastContact <= HEARTBEAT_TIMEOUT_TICKS;
        }
    }

    /**
     * One frozen reload: the pinned rifle stack, selected slot and mode of the rifle, the pinned candidate stack reference
     * and its frozen content with its inventory slot, the complete frozen old loaded content and the deadline.
     */
    private static final class ReloadSession {
        private MagazineReloadPlan plan;
        private int replacementCapacity;

        private final ServerLevel level;
        private final ItemStack stack;
        private final int gunCount;
        private final int gunSlot;
        private final GunMode mode;
        private final int slot;
        private final ItemStack candidateReference;
        private final ItemStack candidateContent;
        private final int candidateSlot;
        private final ItemStack oldContent;
        private final long deadline;
        private int lastAnnounced;

        private ReloadSession(ServerLevel level, ItemStack stack, int gunSlot, GunMode mode, int slot,
              ItemStack candidateReference, ItemStack candidateContent, int candidateSlot, ItemStack oldContent, long deadline) {
            this.level = level;
            this.stack = stack;
            this.gunCount = stack.getCount();
            this.gunSlot = gunSlot;
            this.mode = mode;
            this.slot = slot;
            this.candidateReference = candidateReference;
            this.candidateContent = candidateContent;
            this.candidateSlot = candidateSlot;
            this.oldContent = oldContent;
            this.deadline = deadline;
            this.lastAnnounced = RELOAD_TICKS;
        }

        private ReloadSession(ServerLevel level, ItemStack stack, int gunSlot, GunMode mode, int slot,
              MagazineReloadPlan plan, long deadline) {
            this(level, stack, gunSlot, mode, slot, ItemStack.EMPTY, ItemStack.EMPTY, -1, GunState.getLoaded(stack, slot), deadline);
            this.plan = plan;
            lastAnnounced = plan.duration();
        }

        /**
         * {@return whether every frozen identity and both frozen contents of this reload are still the live state}.
         *
         * <p>The check is a full identity-and-value comparison: the rifle must still be the exact main-hand stack in the exact
         * selected slot with the exact mode and a live level, the candidate inventory slot must still hold the exact same
         * stack reference with the exact same content (so a same-content new stack replacement cancels), and the rifle's old
         * loaded content must still be exactly the frozen old content. Any GUI, death, dimension or slot change cancels.
         */
        private boolean stillValid(ServerPlayer player, ServerLevel currentLevel) {
            if (player.isRemoved() || !player.isAlive() || player.isDeadOrDying() || player.isSpectator()) {
                return false;
            }
            if (player.level() != level || currentLevel != level) {
                return false;
            }
            if (player.getInventory().selected != gunSlot) {
                return false;
            }
            if (player.getMainHandItem() != stack) {
                return false;
            }
            if (stack.getCount() != gunCount) return false;
            if (GunState.getMode(stack) != mode) {
                return false;
            }
            //The mode itself must still be available: a module that was disabled or removed, or a selection that became zero,
            //during the reload makes the current mode unavailable and cancels the swap
            if (!GunModules.isModeAvailable(stack, mode)) {
                return false;
            }
            if (hasMenuOpen(player)) {
                return false;
            }
            if (plan != null) return plan.valid(player.getInventory(), stack, GunState.getLoaded(stack, slot));
            if (candidateSlot < 0 || candidateSlot >= player.getInventory().getContainerSize()) {
                return false;
            }
            //The candidate must still be the exact same stack instance with the exact same content; a new stack that merely
            //holds the same content is a different candidate and cancels the reload
            ItemStack candidateLive = player.getInventory().getItem(candidateSlot);
            if (candidateLive != candidateReference || !ItemStack.matches(candidateLive, candidateContent)) {
                return false;
            }
            //The old loaded content of the rifle must still be exactly what was frozen
            return ItemStack.matches(GunState.getLoaded(stack, slot), oldContent);
        }
    }

    /**
     * One compatible reload candidate: the live stack reference (for identity), an immutable copy of its content (for a value
     * comparison) and the remaining amount it was chosen for.
     */
    private record Candidate(int inventorySlot, ItemStack reference, ItemStack content, int remaining) {
    }

    /**
     * Authoritative endpoints of one accepted shot.
     */
    private record ShotEndpoints(Vec3 from, Vec3 to, Vec3 velocity, int projectileId) {
        private ShotEndpoints(Vec3 from, Vec3 to) { this(from, to, Vec3.ZERO, -1); }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Material resource
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * The material resource of one shot of the loaded slot of the current mode: rounds of a magazine or a chemical amount of
     * a canister.
     *
     * <p>The resource never invents a data format. Rounds are read and written through {@link GunState} on the live loaded
     * magazine item, the chemical is moved through the native chemical handler of the live loaded canister item, and both are
     * committed straight back into the native item container component of the rifle.
     */
    private abstract static class Resource {

        /**
         * {@return the whole amount of the exact material that the current loaded item really holds}.
         */
        abstract int amount();

        /**
         * {@return the failure key when this resource is empty or insufficient}.
         */
        abstract String failureKey();

        /**
         * {@return whether this resource can really deliver exactly {@code requested}, checked with an exact simulation and
         * without mutating anything}.
         *
         * <p>This is the preflight of the shot: it must succeed before any energy is taken, so a shot can never pay its energy
         * for a material that turns out to be undeliverable. A chemical canister is simulated through its native handler, so a
         * canister whose stored amount looks sufficient but whose handler refuses the exact extraction is rejected here.
         *
         * @param requested amount to test
         */
        abstract boolean canPay(int requested);

        /**
         * Moves exactly {@code requested} out of the live loaded item and returns what was really taken.
         *
         * <p>The extraction is real, not simulated twice: an amount that the exact simulation has already accepted is
         * extracted once, and what a handler really returns is what the shot charges. Nothing is written back by the caller
         * when the returned amount is short of the request - it is returned to the same current container instead.
         *
         * @param requested amount to take
         *
         * @return the really taken amount, already committed into the loaded item; {@code null} when nothing could be taken
         */
        @Nullable
        abstract Debit take(int requested);

        /**
         * Writes a taken amount back into the current loaded item of the live rifle stack.
         */
        abstract void refund(ItemStack stack, int amount);

        /**
         * {@return the material resource of a shot of this mode, or {@code null} at once when the loaded item cannot serve it}.
         */
        @Nullable
        private static Resource resolve(ItemStack stack, GunMode mode) {
            int slot = GunResources.slotFor(mode);
            if (slot < 0) {
                //The built-in laser loads no item: a null material is valid for a materialCost-0 shot
                return null;
            }
            ItemStack loaded = GunState.getLoaded(stack, slot);
            if (loaded.isEmpty()) {
                return null;
            }
            if (GunResources.usesMagazine(mode)) {
                if (!(loaded.getItem() instanceof GunMagazineItem magazine) || !GunMagazineItem.isMagazineFor(loaded, mode)) {
                    return null;
                }
                RoundResource rounds = new RoundResource(stack, slot, magazine.capacity(), mode);
                return rounds.amount() > 0 ? rounds : null;
            }
            if (!(loaded.getItem() instanceof GunCanisterItem canister)) {
                return null;
            }
            Holder<Chemical> required = requiredChemical(mode);
            if (required == null || canister.kind().chemical() != required) {
                return null;
            }
            if (storedChemicalOf(loaded, required) <= 0) {
                return null;
            }
            return new ChemicalResource(stack, slot, required);
        }

        /**
         * What was really committed out of the loaded item.
         */
        record Debit(int amount) {
        }
    }

    /**
     * Rounds of the loaded magazine.
     *
     * <p>The round count lives on the magazine item itself ({@link GunState#getRounds(ItemStack)}), so taking one round is a
     * single write of {@code rounds - 1} to the live loaded magazine, committed back into the rifle's container component.
     * The rifle's own rounds are never used as a second source: the magazine inside the rifle is the only truth, so no
     * phantom round can exist. Every write also synchronises the rifle's own rounds component through
     * {@link GunState#setRounds(ItemStack, int)}, so the public {@code GunState.getRounds(rifle)} and the HUD never show a
     * stale count.
     */
    private static final class RoundResource extends Resource {

        private final ItemStack liveRifle;
        private final int slot;
        private final int capacity;
        private final GunMode ammoMode;

        private RoundResource(ItemStack liveRifle, int slot, int capacity, GunMode ammoMode) {
            this.liveRifle = liveRifle;
            this.slot = slot;
            this.capacity = capacity;
            this.ammoMode = ammoMode;
        }

        @Override
        int amount() {
            return Math.min(capacity, Math.max(0, GunState.getRounds(GunState.getLoaded(liveRifle, slot))));
        }

        @Override
        String failureKey() {
            return GunResources.FAILURE_NO_AMMO;
        }

        @Override
        boolean canPay(int requested) {
            return requested >= 0 && amount() >= requested;
        }

        @Nullable
        @Override
        Debit take(int requested) {
            if (requested <= 0) {
                return new Debit(0);
            }
            ItemStack loaded = GunState.getLoaded(liveRifle, slot);
            int rounds = GunState.getRounds(loaded);
            if (requested > rounds) {
                return null;
            }
            int remaining = rounds - requested;
            //The new count is written onto the live loaded magazine, committed back into the rifle, and mirrored onto the
            //rifle's own rounds component so the public getter and the HUD stay in sync
            GunState.setRounds(loaded, remaining);
            GunState.setLoaded(liveRifle, slot, loaded);
            GunState.setRounds(liveRifle, remaining);
            return new Debit(requested);
        }

        @Override
        void refund(ItemStack stack, int amount) {
            if (amount <= 0) {
                return;
            }
            ItemStack loaded = GunState.getLoaded(stack, slot);
            if (loaded.isEmpty() || !(loaded.getItem() instanceof GunMagazineItem magazine) || (GunState.getRounds(loaded) > 0 && !GunMagazineItem.isMagazineFor(loaded, ammoMode))) {
                //The loaded magazine was removed or replaced by an incompatible one in the meantime; never add rounds to it
                return;
            }
            int restored = Math.min(capacity, GunState.getRounds(loaded) + amount);
            GunState.setAmmunition(loaded, GunAmmoType.forMode(ammoMode), restored);
            GunState.setLoaded(stack, slot, loaded);
            GunState.setRounds(stack, restored);
        }
    }

    /**
     * Chemical amount of the loaded canister.
     *
     * <p>The chemical is moved through the native chemical handler of the live loaded canister item only: an exact
     * simulation decides whether the whole amount is really there, and the real extraction returns what was really taken.
     * The taken amount is committed back into the rifle's container component immediately, so no phantom chemical can live
     * in the rifle besides the real canister content.
     */
    private static final class ChemicalResource extends Resource {

        private final ItemStack liveRifle;
        private final int slot;
        private final Holder<Chemical> required;

        private ChemicalResource(ItemStack liveRifle, int slot, Holder<Chemical> required) {
            this.liveRifle = liveRifle;
            this.slot = slot;
            this.required = required;
        }

        @Override
        int amount() {
            return storedChemicalOf(GunState.getLoaded(liveRifle, slot), required);
        }

        @Override
        String failureKey() {
            return GunResources.FAILURE_NO_CANISTER;
        }

        @Override
        boolean canPay(int requested) {
            if (requested <= 0) {
                return true;
            }
            IChemicalHandler handler = chemicalHandler(GunState.getLoaded(liveRifle, slot));
            //The exact simulation, not a stored-amount inspection: a handler that refuses the exact extraction is rejected
            return handler != null && hasExactSimulation(handler, required, requested);
        }

        @Nullable
        @Override
        Debit take(int requested) {
            if (requested <= 0) {
                return new Debit(0);
            }
            ItemStack loaded = GunState.getLoaded(liveRifle, slot);
            IChemicalHandler handler = chemicalHandler(loaded);
            if (handler == null || storedChemicalOf(handler, required) < requested) {
                return null;
            }
            if (!hasExactSimulation(handler, required, requested)) {
                return null;
            }
            ChemicalStack extracted = chemicalHandlerExtract(handler, required, requested);
            int taken = extracted.isEmpty() || !extracted.is(required) ? 0
                  : (int) Math.min(Integer.MAX_VALUE, extracted.getAmount());
            if (taken > 0) {
                //The canister's own current state is committed back, so a foreign change in between is preserved
                GunState.setLoaded(liveRifle, slot, loaded);
            }
            return new Debit(taken);
        }

        @Override
        void refund(ItemStack stack, int amount) {
            if (amount <= 0) {
                return;
            }
            ItemStack loaded = GunState.getLoaded(stack, slot);
            if (loaded.isEmpty() || !(loaded.getItem() instanceof GunCanisterItem canister)
                  || canister.kind().chemical() != required) {
                //The loaded canister was removed or replaced by an incompatible one in the meantime; never add chemical to it
                return;
            }
            IChemicalHandler handler = chemicalHandler(loaded);
            if (handler == null) {
                return;
            }
            handler.insertChemical(new ChemicalStack(required, amount), Action.EXECUTE);
            GunState.setLoaded(stack, slot, loaded);
        }
    }
}
