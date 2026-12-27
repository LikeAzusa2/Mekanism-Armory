package dev.likeazusa2.mekanismarmory.client.weapon;

import dev.likeazusa2.mekanismarmory.client.gun.GunClientState;
import dev.likeazusa2.mekanismarmory.client.pistol.PistolClient;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperClientState;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingKind;
import dev.likeazusa2.mekanismarmory.common.weapon.LoadingTimeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Private, quiet feed clicks follow the rendered rounds. No per-round packets or queued sounds. */
final class WeaponFeedSound {
    private static LocalPlayer owner;
    private static Item weapon;
    private static int last;

    private WeaponFeedSound() {
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !player.isAlive() || player.isSpectator() || mc.screen != null) {
            clear();
            return;
        }
        ItemStack stack = player.getMainHandItem();
        int seated = seated(player, stack);
        if (seated < 0) {
            clear();
            return;
        }
        if (owner != player || weapon != stack.getItem()) {
            owner = player;
            weapon = stack.getItem();
            last = seated;
        } else if (seated > last) {
            // Corrections and missed frames never replay an old click or catch up with a burst.
            last = seated;
            float pitch = weapon instanceof MekaSniperItem ? .77F : weapon instanceof MekaPistolItem ? 1.19F : 1F;
            player.playSound(ArmorySounds.WEAPON_FEED.get(), .23F, pitch);
        }
    }

    private static int seated(LocalPlayer player, ItemStack stack) {
        var id = player.getUUID();
        if (stack.getItem() instanceof MekaRifleItem && GunClientState.isHudReloading()) {
            LoadingKind kind = GunClientState.reloadKindFor(id);
            if (kind == LoadingKind.LOOSE || kind == LoadingKind.FILL_SWAP) {
                return LoadingTimeline.inserted(GunClientState.reloadElapsedFor(id), GunClientState.plannedRoundsFor(id), 16, 2);
            }
        } else if (stack.getItem() instanceof MekaSniperItem) {
            var phase = SniperClientState.phaseFor(id, stack);
            if (phase == SniperPhase.RELOAD_LOOSE || phase == SniperPhase.RELOAD_FILL_SWAP) {
                var state = SniperClientState.serverStateFor(id, stack);
                if (state != null) return LoadingTimeline.inserted(SniperClientState.phaseElapsedTicksFor(id, stack, 0),
                      state.plannedRounds(), 24, 8);
            }
        } else if (stack.getItem() instanceof MekaPistolItem) {
            return PistolClient.seatedRounds(player);
        }
        return -1;
    }

    static void clear() {
        owner = null;
        weapon = null;
        last = 0;
    }
}
