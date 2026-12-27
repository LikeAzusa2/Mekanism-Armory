package dev.likeazusa2.mekanismarmory.client.weapon;

import com.mojang.blaze3d.platform.InputConstants;
import dev.likeazusa2.mekanismarmory.client.gun.GunInputHandler;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperAmmoRadial;
import dev.likeazusa2.mekanismarmory.client.gun.GunMagazineRadial;
import dev.likeazusa2.mekanismarmory.common.gun.GunAmmoType;
import dev.likeazusa2.mekanismarmory.common.gun.GunMagazineVariant;
import dev.likeazusa2.mekanismarmory.common.gun.GunMode;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperControls;
import dev.likeazusa2.mekanismarmory.client.pistol.PistolClient;
import dev.likeazusa2.mekanismarmory.client.pistol.StarMagazineWheel;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.network.GunControlPayload;
import dev.likeazusa2.mekanismarmory.common.network.OpenSupplyPayload;
import dev.likeazusa2.mekanismarmory.common.network.SniperControlPayload;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
import dev.likeazusa2.mekanismarmory.common.weapon.ReloadKeyTiming;
import java.util.Objects;
import java.util.UUID;
import mekanism.common.registries.MekanismItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;

/** Native R edges run immediately, before tick-driven trigger release; polling also advances a held wheel. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class WeaponReloadInput {
    private static final java.util.Set<Integer> SCANS_DOWN = new java.util.HashSet<>();
    private static final ReloadKeyTiming.PressLatch PRESS = new ReloadKeyTiming.PressLatch();
    private static long clientTick;
    private static boolean pending;
    private static LocalPlayer player;
    private static ClientLevel level;
    private static UUID weapon;
    private static int slot;
    private static Screen wheel;
    private static boolean sniperPending;
    private static boolean pistolPending;
    private static GunMode rifleMode;
    private WeaponReloadInput() { }

    public static void tick() {
        // Drain native clicks outside valid context as well; queued GUI clicks must never replay later.
        while (GunInputHandler.RELOAD_KEY.consumeClick()) { }
        update(physicalDown(GunInputHandler.RELOAD_KEY), ++clientTick, false);
    }

    private static void update(boolean down, long currentTick, boolean nativeEdge) {
        Minecraft mc = Minecraft.getInstance();
        boolean valid = pending ? validPending(mc) : validStart(mc);
        if (pending && !valid) abort(mc);
        boolean pressed = PRESS.sample(down, valid, currentTick);
        // Polling may advance/cancel a gesture, but only a real PRESS callback may start one.
        if (nativeEdge && pressed && !pending) {
            if ((mc.options.keyShift.isDown() || mc.player.isShiftKeyDown())
                  && mc.player.getOffhandItem().is(MekanismItems.PORTABLE_QIO_DASHBOARD)) {
                PacketDistributor.sendToServer(new OpenSupplyPayload(mc.player.getInventory().selected));
                return;
            }
            if (mc.player.getMainHandItem().getItem() instanceof MekaPistolItem) {
                if (PistolClient.reloading(mc.player)) return;
                PistolClient.beginReload();
                player = mc.player; level = mc.level; slot = player.getInventory().selected;
                pistolPending = true;
                pending = true;
            } else if (mc.player.getMainHandItem().getItem() instanceof MekaSniperItem) {
                SniperControls.beginReloadInput();
                player = mc.player; level = mc.level; slot = player.getInventory().selected;
                weapon = SniperState.getWeaponId(player.getMainHandItem());
                sniperPending = true;
                pending = true;
            } else if (mc.player.getMainHandItem().getItem() instanceof MekaRifleItem && mc.getConnection() != null) {
                GunInputHandler.stopForReload();
                GunMode mode = GunState.getMode(mc.player.getMainHandItem());
                if (GunAmmoType.forMode(mode) == null) {
                    PacketDistributor.sendToServer(new GunControlPayload(GunControlPayload.Action.RELOAD));
                } else {
                    player = mc.player; level = mc.level; slot = player.getInventory().selected;
                    rifleMode = mode; sniperPending = false;
                    pending = true;
                }
            }
        }
        if (pending) {
            // Native key edges share the client tick counter; repeats never advance the hold duration.
            if (wheel == null && PRESS.opensRadial(currentTick)) {
                wheel = pistolPending ? new StarMagazineWheel() : sniperPending ? new SniperAmmoRadial() : new GunMagazineRadial();
                mc.setScreen(wheel);
            }
            if (!down) {
                if (wheel == null) {
                    if (mc.getConnection() != null) {
                        if (pistolPending) PistolClient.reload(-1);
                        else if (sniperPending) PacketDistributor.sendToServer(new SniperControlPayload(SniperControlPayload.Action.RELOAD));
                        else PacketDistributor.sendToServer(new GunControlPayload(GunControlPayload.Action.RELOAD));
                    }
                } else {
                    if (mc.getConnection() != null && wheel instanceof StarMagazineWheel starWheel) {
                        if (starWheel.selected() >= 0) PistolClient.reload(starWheel.selected());
                    } else if (mc.getConnection() != null && wheel instanceof SniperAmmoRadial sniperWheel) {
                        SniperAmmoType selected = sniperWheel.selected();
                        if (selected != null) PacketDistributor.sendToServer(new SniperControlPayload(
                              selected == SniperAmmoType.STARPIERCER ? SniperControlPayload.Action.LOAD_STARPIERCER : SniperControlPayload.Action.LOAD_NULLPOINT));
                    } else if (mc.getConnection() != null && wheel instanceof GunMagazineRadial magazineWheel) {
                        var selected = magazineWheel.selected();
                        if (selected != null) PacketDistributor.sendToServer(new GunControlPayload(selected == GunMagazineVariant.NORMAL
                              ? GunControlPayload.Action.RELOAD_NORMAL_MAGAZINE : GunControlPayload.Action.RELOAD_HIGH_CAPACITY_MAGAZINE));
                    }
                    mc.setScreen(null);
                }
                clearPending();
            }
        }
    }

    private static boolean validStart(Minecraft mc) {
        return mc.player != null && SniperControls.validContext(mc, mc.player)
              && (mc.player.getMainHandItem().getItem() instanceof MekaPistolItem
                    || mc.player.getMainHandItem().getItem() instanceof MekaSniperItem
                    || mc.player.getMainHandItem().getItem() instanceof MekaRifleItem);
    }

    private static boolean validPending(Minecraft mc) {
        if (mc.player != player || mc.level != level || player == null || !mc.isWindowActive()
              || !player.isAlive() || player.isDeadOrDying() || player.isSpectator()
              || player.getInventory().selected != slot
              || !(player.getMainHandItem().getItem() instanceof MekaPistolItem || player.getMainHandItem().getItem() instanceof MekaSniperItem
                    || player.getMainHandItem().getItem() instanceof MekaRifleItem)
              || (wheel == null ? mc.screen != null : mc.screen != wheel)) return false;
        if (pistolPending) return player.getMainHandItem().getItem() instanceof MekaPistolItem;
        if (sniperPending) {
            if (!(player.getMainHandItem().getItem() instanceof MekaSniperItem)) return false;
            UUID current = SniperState.getWeaponId(player.getMainHandItem());
            if (weapon == null) weapon = current;
            return Objects.equals(weapon, current);
        }
        // As with the firing latch, an ordinary authoritative component sync may replace the client stack instance.
        return player.getMainHandItem().getItem() instanceof MekaRifleItem && rifleMode != null
              && GunState.getMode(player.getMainHandItem()) == rifleMode && GunAmmoType.forMode(rifleMode) != null;
    }

    private static void abort(Minecraft mc) {
        if (wheel != null && mc.screen == wheel) mc.setScreen(null);
        clearPending();
    }

    private static void clearPending() {
        pending = false; wheel = null; player = null; level = null; weapon = null;
        rifleMode = null; sniperPending = false; pistolPending = false; slot = -1;
    }

    public static boolean blocksAttack() { return pending; }
    public static void reset() { abort(Minecraft.getInstance()); PRESS.reset(physicalDown(GunInputHandler.RELOAD_KEY)); }

    public static boolean physicalDown(KeyMapping mapping) {
        Minecraft mc = Minecraft.getInstance();
        InputConstants.Key key = mapping.getKey();
        if (key.getValue() < 0) return false;
        if (key.getType() == InputConstants.Type.MOUSE) return GLFW.glfwGetMouseButton(mc.getWindow().getWindow(), key.getValue()) == GLFW.GLFW_PRESS;
        if (key.getType() == InputConstants.Type.SCANCODE) {
            return SCANS_DOWN.contains(key.getValue());
        }
        return InputConstants.isKeyDown(mc.getWindow().getWindow(), key.getValue());
    }

    @SubscribeEvent public static void onKey(InputEvent.Key event) {
        if (event.getAction() == GLFW.GLFW_RELEASE) SCANS_DOWN.remove(event.getScanCode());
        else if (event.getAction() == GLFW.GLFW_PRESS) SCANS_DOWN.add(event.getScanCode());
        else return; // A repeat is neither a new press nor an observed release.
        if (GunInputHandler.RELOAD_KEY.matches(event.getKey(), event.getScanCode())) {
            update(event.getAction() == GLFW.GLFW_PRESS, clientTick, true);
        }
    }

    @SubscribeEvent public static void onMouseButton(InputEvent.MouseButton.Post event) {
        if ((event.getAction() == GLFW.GLFW_PRESS || event.getAction() == GLFW.GLFW_RELEASE)
              && GunInputHandler.RELOAD_KEY.matchesMouse(event.getButton())) {
            update(event.getAction() == GLFW.GLFW_PRESS, clientTick, true);
        }
    }
}
