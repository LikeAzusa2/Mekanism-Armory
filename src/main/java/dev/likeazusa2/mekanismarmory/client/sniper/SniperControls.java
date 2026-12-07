package dev.likeazusa2.mekanismarmory.client.sniper;

import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.network.SniperControlPayload;
import dev.likeazusa2.mekanismarmory.common.network.SniperControlPayload.Action;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponReloadInput;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/** Remappable native attack hold. Physical release and invalid-context cancellation are different wire actions. */
public final class SniperControls {
    private static LocalPlayer playerObject;
    private static ClientLevel world;
    private static UUID weapon;
    private static ItemStack latchedStack = ItemStack.EMPTY;
    private static int slot = -1;
    private static long lastHeartbeat;
    private static boolean charging;
    private static boolean releaseRequired;
    private static boolean releasePending;
    private static boolean requirePhysicalRelease;
    private static boolean contextWasValid;

    private SniperControls() { }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        boolean held = mc.options.keyAttack.isDown() || requirePhysicalRelease && WeaponReloadInput.physicalDown(mc.options.keyAttack);
        if (player == null || mc.level == null) {
            reset();
            return;
        }
        if (playerObject != player || world != mc.level) {
            cancel();
            playerObject = player;
            world = mc.level;
            releaseRequired = held;
            SniperView.reset();
        }
        ItemStack stack = player.getMainHandItem();
        SniperView.tickLocal(player);
        if (WeaponReloadInput.blocksAttack()) {
            if (WeaponReloadInput.physicalDown(mc.options.keyAttack)) held = requirePhysicalRelease = true;
            if (!held) releaseAttack();
            else releaseRequired = true;
            return;
        }
        boolean valid = validContext(mc, player) && stack.getItem() instanceof MekaSniperItem;
        UUID currentWeapon = valid ? SniperState.getWeaponId(stack) : null;
        if (!valid || charging && (slot != player.getInventory().selected || weapon != null && !Objects.equals(weapon, currentWeapon))) {
            // In particular: a full hold followed by focus/slot/screen loss must NEVER become a shot.
            if (charging || contextWasValid) cancel();
            if (held) releaseRequired = true;
            contextWasValid = false;
            if (!held) releaseAttack();
            return;
        }
        contextWasValid = true;
        if (charging) {
            // The server may assign the first persistent ID on CHARGE_DOWN. Adopting it is not a weapon switch.
            if (weapon == null && currentWeapon != null) weapon = currentWeapon;
            latchedStack = stack;
        }
        if (!held) {
            releaseAttack();
            return;
        }
        if (mc.gameMode != null && mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
        long now = mc.level.getGameTime();
        if (!charging && !releaseRequired) {
            // Keep sending heartbeats only for this weapon identity and this selected slot.
            charging = true;
            weapon = currentWeapon;
            latchedStack = stack;
            slot = player.getInventory().selected;
            lastHeartbeat = now;
            send(Action.CHARGE_DOWN);
        } else if (charging && (now < lastHeartbeat || now - lastHeartbeat >= 5)) {
            lastHeartbeat = now;
            send(Action.CHARGE_DOWN);
        }
    }

    public static void reload() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !validContext(mc, mc.player) || !(mc.player.getMainHandItem().getItem() instanceof MekaSniperItem)) return;
        // Ordered packets: abort the charge without firing it, then request reload. Server validates recovery/resources.
        cancel();
        releaseRequired = mc.options.keyAttack.isDown();
        send(Action.RELOAD);
        releasePending = true;
    }

    public static void beginReloadInput() {
        Minecraft mc = Minecraft.getInstance();
        // This runs before tick() and therefore before any same-tick attack release can launch a shot.
        boolean notified = charging || contextWasValid;
        cancel();
        // Even an unlatched client must tell a server which may still be charging about the cancellation.
        if (!notified) send(Action.CANCEL);
        releasePending = true;
        releaseRequired = mc.options.keyAttack.isDown();
        requirePhysicalRelease = releaseRequired;
        contextWasValid = false;
    }

    public static boolean validContext(Minecraft mc, LocalPlayer player) {
        return player.isAlive() && !player.isDeadOrDying() && !player.isSpectator() && mc.screen == null && mc.isWindowActive();
    }

    private static void cancel() {
        Minecraft mc = Minecraft.getInstance();
        if (charging || contextWasValid) {
            send(Action.CANCEL);
            releasePending = true;
            if (playerObject != null) {
                ItemStack stack = latchedStack.isEmpty() ? playerObject.getMainHandItem() : latchedStack;
                SniperClientState.cancelLocal(playerObject.getUUID(), stack);
            }
        }
        charging = false;
        latchedStack = ItemStack.EMPTY;
        slot = -1;
        weapon = null;
    }

    private static void releaseAttack() {
        // CANCEL/RELOAD blocks server heartbeats until an actual release. A cancelled local latch
        // must still acknowledge that release before a quick new press can begin another charge.
        if (charging || releasePending) send(Action.CHARGE_RELEASE);
        releaseRequired = releasePending = charging = requirePhysicalRelease = false;
        latchedStack = ItemStack.EMPTY;
    }

    private static void send(Action action) {
        if (Minecraft.getInstance().getConnection() != null) PacketDistributor.sendToServer(new SniperControlPayload(action));
    }

    static void reset() {
        playerObject = null;
        world = null;
        weapon = null;
        latchedStack = ItemStack.EMPTY;
        slot = -1;
        charging = releaseRequired = releasePending = contextWasValid = requirePhysicalRelease = false;
    }
}
