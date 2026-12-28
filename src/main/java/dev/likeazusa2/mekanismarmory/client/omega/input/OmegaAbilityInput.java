package dev.likeazusa2.mekanismarmory.client.omega.input;

import com.mojang.blaze3d.platform.InputConstants;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.network.OmegaAbilityPayload;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Client input of the Omega abilities: the remappable Vector Fold key and the per-tick client state clock.
 *
 * <p>The fold key is a normal remappable {@link KeyMapping} (default {@code Z}). A click is only turned into a
 * {@link OmegaAbilityPayload.Action#FOLD} intent while the full client context holds: a live, non-spectator player with no
 * open screen and an active window. The server re-validates the whole fold (boots unit, energy, cooldown, landing box), so the
 * client never sends a coordinate, a direction or a target. Every queued click is drained each tick, so a click made in a GUI
 * is discarded rather than replayed later.
 *
 * <p>The same subscriber advances {@link OmegaAbilityClientState} once per client tick and resets it on logout, so the HUD
 * feedback expires naturally and never survives a session boundary.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class OmegaAbilityInput {

    /** Remappable Vector Fold key; registered on the MOD bus by {@link OmegaAbilityKeyMappings}. */
    public static final KeyMapping FOLD_KEY = new KeyMapping(
          "key.mekanismarmory.omega_fold", InputConstants.Type.KEYSYM, InputConstants.KEY_Z,
          KeyMapping.CATEGORY_GAMEPLAY);

    private OmegaAbilityInput() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Pre event) {
        OmegaAbilityClientState.tick();
        FoldHud.tick();
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        //Drain every queued click so a click made outside the valid context is discarded, never replayed.
        boolean clicked = FOLD_KEY.consumeClick();
        while (FOLD_KEY.consumeClick()) {
            //Discard extra queued clicks.
        }
        if (!clicked || player == null || minecraft.level == null) {
            return;
        }
        if (!validContext(minecraft, player)) {
            return;
        }
        if (minecraft.getConnection() == null) {
            return;
        }
        PacketDistributor.sendToServer(new OmegaAbilityPayload(OmegaAbilityPayload.Action.FOLD));
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        FoldHud.reset();
        OmegaAbilityClientState.reset();
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        FoldHud.reset();
        OmegaAbilityClientState.reset();
    }

    private static boolean validContext(Minecraft minecraft, LocalPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.isDeadOrDying()) {
            return false;
        }
        if (minecraft.screen != null) {
            return false;
        }
        return minecraft.isWindowActive();
    }
}
