package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.platform.InputConstants;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponClientDispatch;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponReloadInput;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.network.GunControlPayload;
import java.util.UUID;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * Client input of the Meka-Rifle: the left-button firing latch, the remappable reload key and the suppression of vanilla
 * attack/mining while a rifle is held in the main hand.
 *
 * <h2>Firing latch</h2>
 * The latch is driven by the real, remappable attack key mapping. The first valid tick sends {@code FIRE_DOWN}, a
 * heartbeat is sent every {@value #HEARTBEAT} ticks, and exactly one {@code FIRE_UP} is sent when the latch ends.
 *
 * <p>The latch deliberately does <em>not</em> remember the {@link ItemStack} instance: normal authoritative energy or
 * data-component synchronisation can hand the client a fresh stack object for the very same held rifle, and that must not
 * interrupt an otherwise valid hold. It tracks the selected inventory slot, the firing mode, the current player and the
 * current world instead. A slot or mode change ends the old latch with {@code FIRE_UP}, requires the attack button to be
 * physically released, and never sends a new {@code FIRE_DOWN} in the same tick.
 *
 * <p>The latch ends with one {@code FIRE_UP} on: attack release, open screen, window focus loss, death, spectator, main-hand
 * switch away from a rifle, slot/mode change, player change, world change and disconnect. While no valid context exists the
 * button is considered still held, so a later return to a valid context cannot resume firing until the player really
 * releases and presses again.
 *
 * <h2>Reload key and local screens</h2>
 * The reload key is its own remappable mapping. Every queued click is drained each tick; only a click while the full valid
 * context holds is turned into a {@code RELOAD} intent, so a click made in a GUI or with another item selected is
 * discarded rather than replayed later.
 *
 * <p>Opening a local screen also sends a separate {@code CANCEL_RELOAD} intent on the first client tick that sees a new
 * screen while a rifle is held. The pause screen and the plain inventory screen do not necessarily change the server-side
 * container menu, so the authoritative reload tick cannot detect them on its own. This intent is separate from
 * {@code FIRE_UP}: the same release is also sent for an ordinary trigger release, which must never cancel a reload.
 *
 * <h2>Vanilla attack/mining suppression</h2>
 * {@link InputEvent.InteractionKeyMappingTriggered} is fired for both the initial attack and the held/continued attack
 * (see the native {@code Minecraft.startAttack}/{@code continueAttack} paths), so cancelling it with the hand swing
 * disabled suppresses both attacking and mining without touching the private vanilla miss-time field. An already running
 * block destruction is cleared with the native {@code MultiPlayerGameMode.stopDestroyBlock()}. The attack key mapping is
 * never re-bound and the native right-use (ADS) is never intercepted.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class GunInputHandler {

    /** Heartbeat period, in client ticks. */
    private static final int HEARTBEAT = 5;

    /** Remappable reload key; registered on the MOD bus by {@link GunKeyMappings}. */
    public static final KeyMapping RELOAD_KEY = new KeyMapping(
          "key.mekanismarmory.gun_reload", InputConstants.Type.KEYSYM, InputConstants.KEY_R,
          KeyMapping.CATEGORY_GAMEPLAY);

    /** Whether a local screen was open on the previous client tick, used to send one cancel intent per screen opening. */
    private static boolean screenOpen;
    /** Whether the firing latch is currently held. */
    private static boolean firing;
    /** Client tick of the last heartbeat (or of the initial press). */
    private static long lastBeat = Long.MIN_VALUE;
    /** Selected hotbar slot the latch belongs to; a slot change ends the latch. */
    private static int latchedSlot = -1;
    /** Mode the latch belongs to; a mode change ends the latch. */
    @Nullable
    private static GunMode latchedMode;
    /** Set when the latch ended without the attack button being released; blocks re-arming until the button is released. */
    private static boolean releaseRequired;
    /** World the latch was validated in. */
    @Nullable
    private static ClientLevel trackedWorld;
    /** Player the latch was validated for. */
    @Nullable
    private static UUID trackedPlayer;
    /**
     * The exact {@link LocalPlayer} instance the latch was validated for. A respawn replaces the {@code LocalPlayer} object
     * while its UUID (and the world) can stay the same, so tracking the object identity as well is what stops a respawn from
     * inheriting the old latch.
     */
    @Nullable
    private static LocalPlayer trackedPlayerObject;

    private GunInputHandler() {
    }

    // ------------------------------------------------------------------ vanilla attack suppression

    /**
     * Cancels the vanilla attack input while a rifle is held in the main hand, for both the initial attack and the
     * continued (held) attack, and never swings the hand. The right-use (ADS) is left completely untouched.
     */
    @SubscribeEvent
    public static void onInteractionKey(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack()) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null && WeaponClientDispatch.handlesAttack(player.getMainHandItem())) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    // ------------------------------------------------------------------ per-tick latch

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || level == null) {
            WeaponReloadInput.reset();
            WeaponClientDispatch.tick();
            trackedWorld = null;
            trackedPlayer = null;
            trackedPlayerObject = null;
            releaseRequired = false;
            screenOpen = minecraft.screen != null;
            release(notifyServer());
            return;
        }

        //A local pause/inventory screen does not necessarily open a server-side menu. Send one explicit cancel intent on the
        //first tick that observes the opening; the server binds it to the exact rifle it still validates in the main hand.
        boolean hasScreen = minecraft.screen != null || !minecraft.isWindowActive();
        if (hasScreen && !screenOpen && canCancelPendingReload(player)) {
            PacketDistributor.sendToServer(new GunControlPayload(GunControlPayload.Action.CANCEL_RELOAD));
        }
        screenOpen = hasScreen;

        boolean contextChanged = trackedWorld != level || trackedPlayerObject != player
              || !player.getUUID().equals(trackedPlayer);
        if (contextChanged) {
            //A new world, a new player or a replaced LocalPlayer object (respawn) can never inherit the old latch; the
            //button must be released first.
            release(notifyServer());
            releaseRequired = minecraft.options.keyAttack.isDown();
            trackedWorld = level;
            trackedPlayer = player.getUUID();
            trackedPlayerObject = player;
        }

        //The reload key is drained every tick; a click outside the valid context is discarded, never replayed.
        WeaponReloadInput.tick();
        // Reload cancellation must reach the sniper latch before a physical release in the same tick can fire it.
        WeaponClientDispatch.tick();

        boolean valid = isValidContext(minecraft, player) && !WeaponReloadInput.blocksAttack();
        boolean attackHeld = minecraft.options.keyAttack.isDown()
              || releaseRequired && WeaponReloadInput.physicalDown(minecraft.options.keyAttack);
        if (!attackHeld) {
            //Physical release: the button is no longer held, so a later press may arm the latch again.
            releaseRequired = false;
            release(notifyServer());
            return;
        }
        if (!valid) {
            //GUI, focus loss, death, spectator, no rifle, or a changed world/player: stop once and wait for a real release.
            release(notifyServer());
            releaseRequired = true;
            return;
        }

        //Clear a block destruction that was already running when the rifle was drawn or when the attack input started.
        if (minecraft.gameMode != null && minecraft.gameMode.isDestroying()) {
            minecraft.gameMode.stopDestroyBlock();
        }

        ItemStack stack = player.getMainHandItem();
        int slot = player.getInventory().selected;
        GunMode mode = GunState.getMode(stack);
        long now = level.getGameTime();

        if (firing) {
            if (slot != latchedSlot || latchedMode != mode) {
                //Release the old latch first; no FIRE_DOWN may follow in this tick.
                release(notifyServer());
                releaseRequired = true;
                return;
            }
            if (now < lastBeat || now - lastBeat >= HEARTBEAT) {
                lastBeat = now;
                PacketDistributor.sendToServer(new GunControlPayload(GunControlPayload.Action.FIRE_DOWN));
            }
        } else if (!releaseRequired) {
            firing = true;
            GunBeamRenderer.beginLocal(player.getUUID());
            latchedSlot = slot;
            latchedMode = mode;
            lastBeat = now;
            PacketDistributor.sendToServer(new GunControlPayload(GunControlPayload.Action.FIRE_DOWN));
        }
    }

    /**
     * Whether the full client firing context holds: a living, non-spectator player who is not dying, no open screen,
     * an active window, and a rifle in the main hand. The server re-validates everything; this only stops obviously
     * impossible input.
     */
    private static boolean isValidContext(Minecraft minecraft, LocalPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.isDeadOrDying()) {
            return false;
        }
        if (minecraft.screen != null) {
            return false;
        }
        if (!minecraft.isWindowActive()) {
            return false;
        }
        return isRifle(player.getMainHandItem());
    }

    /**
     * Whether a screen-open cancel intent is worth sending: the player is alive and playing, really holds a rifle in the main
     * hand and a connection exists. Whether a reload is actually pending is deliberately not checked here: a reload just
     * requested by {@code RELOAD} may not have been announced yet, and a stale cancel is a harmless no-op server-side.
     */
    private static boolean canCancelPendingReload(LocalPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.isDeadOrDying()) {
            return false;
        }
        return isRifle(player.getMainHandItem()) && notifyServer();
    }

    private static boolean isRifle(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof MekaRifleItem;
    }

    /** {@return whether the client connection is present, so a FIRE_UP can actually reach a server} */
    private static boolean notifyServer() {
        return Minecraft.getInstance().getConnection() != null;
    }

    /**
     * Ends the firing latch. Exactly one {@code FIRE_UP} is sent when a latch was actually held and the connection is
     * still present; a disconnect or a latch that was never armed sends nothing.
     */
    private static void release(boolean notify) {
        boolean wasFiring = firing;
        GunBeamRenderer.stopLocal(trackedPlayer);
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            GunBeamRenderer.stopLocal(player.getUUID());
        }
        firing = false;
        latchedSlot = -1;
        latchedMode = null;
        lastBeat = Long.MIN_VALUE;
        if (wasFiring && notify) {
            PacketDistributor.sendToServer(new GunControlPayload(GunControlPayload.Action.FIRE_UP));
        }
    }

    public static void stopForReload() {
        release(notifyServer());
        releaseRequired = true;
    }

    // ------------------------------------------------------------------ lifecycle

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        WeaponReloadInput.reset();
        //Disconnect: drop the latch without sending (the connection is gone).
        trackedWorld = null;
        trackedPlayer = null;
        trackedPlayerObject = null;
        releaseRequired = false;
        screenOpen = false;
        release(false);
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        WeaponReloadInput.reset();
        trackedWorld = null;
        trackedPlayer = null;
        trackedPlayerObject = null;
        releaseRequired = false;
        screenOpen = false;
        release(false);
    }

    /** {@return whether the firing latch is currently held} */
    public static boolean isFiring() {
        return firing;
    }

    /** Re-checked in the render pass as well as the tick, so physical release never leaves one more visible frame. */
    static boolean isBeamContextActive(GunMode mode) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        return firing && !releaseRequired && player != null && trackedPlayerObject == player && trackedWorld == minecraft.level
              && minecraft.options.keyAttack.isDown() && isValidContext(minecraft, player)
              && player.getInventory().selected == latchedSlot && latchedMode == mode
              && GunState.getMode(player.getMainHandItem()) == mode;
    }
}
