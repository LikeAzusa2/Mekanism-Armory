package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;

/** Shared five-tick visual ADS blend. Native use state remains the only aiming authority. */
public final class RifleAim {
    private static final Map<UUID, View> VIEWS = new HashMap<>();
    private static ClientLevel world;

    private RifleAim() { }

    public static float progress(AbstractClientPlayer player, float partialTick) {
        ClientLevel level = (ClientLevel) player.level();
        if (world != level) {
            clear();
            world = level;
        }
        if (!holdsRifle(player)) {
            VIEWS.remove(player.getUUID());
            return 0;
        }
        int slot = player.getInventory().selected;
        View view = VIEWS.get(player.getUUID());
        double now = player.tickCount + Mth.clamp(partialTick, 0, 1);
        if (view == null || view.player != player || view.slot != slot) {
            view = new View(player, slot, now, new Transition(now));
            VIEWS.put(player.getUUID(), view);
        }
        boolean aiming = player.isUsingItem() && player.getUsedItemHand() == InteractionHand.MAIN_HAND
              && player.getUseItem().getItem() instanceof MekaRifleItem
              && !GunClientState.isReloadingFor(player.getUUID());
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player) aiming &= mc.screen == null && mc.isWindowActive();
        // Do not use ItemStack identity: authoritative energy/component sync replaces an otherwise unchanged held stack.
        return view.transition.sample(now, aiming);
    }

    // Called after progress() has resolved the current player and hotbar slot for this frame.
    static float drawProgress(AbstractClientPlayer player, float partialTick) {
        View view = VIEWS.get(player.getUUID());
        if (view == null) return 1F;
        double elapsed = player.tickCount + Mth.clamp(partialTick, 0, 1) - view.selectedAt;
        return Mth.clamp((float) (elapsed / 8.0), 0F, 1F);
    }

    static void tick(ClientLevel level) {
        for (AbstractClientPlayer player : level.players()) progress(player, 0);
        VIEWS.keySet().removeIf(uuid -> level.getPlayerByUUID(uuid) == null);
    }

    static void clear() {
        world = null;
        VIEWS.clear();
    }

    private static boolean holdsRifle(AbstractClientPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.getMainHandItem().getItem() instanceof MekaRifleItem;
    }

    private record View(AbstractClientPlayer player, int slot, double selectedAt, Transition transition) { }

    /** Advance the underlying blend linearly; ease only its output so reversing never restarts from an endpoint. */
    static final class Transition {
        private static final double TICKS = 5;
        private double start;
        private float from;
        private boolean entering;

        Transition(double now) { start = now; }

        float sample(double now, boolean aiming) {
            float value = Mth.clamp((float) (from + (entering ? 1 : -1) * Math.max(0, now - start) / TICKS), 0, 1);
            if (entering != aiming) {
                from = value;
                start = now;
                entering = aiming;
            }
            return value * value * (3 - 2 * value);
        }
    }
}
