package dev.likeazusa2.mekanismarmory.client.omega;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.omega.OmegaArmorGeometry.Piece;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaItems;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

/**
 * MOD-bus self-registration of the Meka-Omega client render scope.
 *
 * <p>The parent {@code OmegaArmorItem} deliberately does not override {@code initializeClient}; instead this subscriber
 * registers the native {@link OmegaClientExtensions} for all four Omega armor items through the standard
 * {@link RegisterClientExtensionsEvent}, exactly like {@code GunModelRegistry}/{@code SniperModels} self-register their
 * client extensions. The original {@code ISpecialGear}/{@code ICustomArmor} contract and the item IDs stay unchanged.
 *
 * <p>It also installs the runtime geometry reload listener so the parsed OBJ meshes are rebuilt on every resource reload.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class OmegaArmorModels {

    private OmegaArmorModels() {
    }

    @SubscribeEvent
    public static void registerClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(OmegaClientExtensions.of(Piece.HELMET), ArmoryOmegaItems.OMEGA_HELMET.get());
        event.registerItem(OmegaClientExtensions.of(Piece.BODYARMOR), ArmoryOmegaItems.OMEGA_BODYARMOR.get());
        event.registerItem(OmegaClientExtensions.of(Piece.LEGGINGS), ArmoryOmegaItems.OMEGA_LEGGINGS.get());
        event.registerItem(OmegaClientExtensions.of(Piece.BOOTS), ArmoryOmegaItems.OMEGA_BOOTS.get());
    }

    @SubscribeEvent
    public static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(OmegaArmorGeometry.reloadListener());
    }
}
