package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.MekaRifleItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;

/**
 * Modest native aim-down-sights (ADS) field-of-view narrowing for the Meka-Rifle.
 *
 * <h2>Why an event, not a stored value</h2>
 * The narrowing is applied by multiplying the <em>current</em> modifier that the native pipeline already computed, so the
 * native sprint, speed, fluid and any other legitimate FOV modifier is preserved by composition rather than replaced. The
 * factor is only ever applied while the player is genuinely aiming the rifle in the main hand; the moment the right-use ends
 * the native FOV is restored automatically with no bookkeeping, no stored global FOV and no mutation of the user's options.
 *
 * <h2>Exact acceptance conditions</h2>
 * The narrowing requires <em>all</em> of:
 * <ul>
 *     <li>the event player is the actual client {@link LocalPlayer} instance ({@code Minecraft.getInstance().player}) and is a
 *         living player; no other entity's or a stale player reference's FOV is ever touched;</li>
 *     <li>that player is currently using an item;</li>
 *     <li>the used hand is the native {@link InteractionHand#MAIN_HAND};</li>
 *     <li>the item in the main hand is a {@link MekaRifleItem};</li>
 *     <li>the native use item ({@link LocalPlayer#getUseItem()}) is a {@link MekaRifleItem}.
 * </ul>
 * The last two are type checks only: the raw use-item stack is never compared by reference, because normal authoritative
 * energy/data-component sync hands the client a fresh stack object for the very same held rifle.
 *
 * <h2>Authority</h2>
 * Aiming is a purely client-side native item use; no server packet is added and the server never reads an FOV. The event
 * fires on the client game bus only, so a dedicated server never loads this class.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class GunFovModifier {

    /**
     * Multiplier applied to the native FOV modifier while aiming. {@code 0.82} is a restrained ~18% narrowing: enough to
     * read as aiming down the sights without a jarring zoom.
     */
    private static final float ADS_FOV_FACTOR = 0.82F;

    private GunFovModifier() {
    }

    @SubscribeEvent
    public static void onComputeFov(ComputeFovModifierEvent event) {
        Player player = event.getPlayer();
        LocalPlayer local = Minecraft.getInstance().player;
        //Only the one actual local player's own view is affected; observers, other players and stale player objects never narrow.
        if (local == null || player != local) {
            return;
        }
        if (!local.isAlive() || !local.isUsingItem()) {
            return;
        }
        if (local.getUsedItemHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (!(local.getMainHandItem().getItem() instanceof MekaRifleItem)) {
            return;
        }
        //Read the native use item as a type check rather than comparing a raw ItemStack reference: normal sync can hand the
        //client a fresh stack object for the very same held rifle, so reference identity must never gate the narrowing.
        ItemStack useItem = local.getUseItem();
        if (!(useItem.getItem() instanceof MekaRifleItem)) {
            return;
        }
        //Compose with whatever the native pipeline already produced (sprint, speed, other mods) by scaling it, never
        //overwriting it. A non-finite or non-positive modifier is left untouched.
        float current = event.getNewFovModifier();
        if (!Float.isFinite(current) || current <= 0F) {
            return;
        }
        event.setNewFovModifier(current * ADS_FOV_FACTOR);
    }
}