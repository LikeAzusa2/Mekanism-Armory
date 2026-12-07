package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * Server-side event driving of the Omega defense.
 *
 * <p>Three native hooks feed the pipeline:
 * <ul>
 *     <li>{@link LivingIncomingDamageEvent}: the cap, phase and shield layers reduce the incoming damage of one
 *     hit. This listener never decides a lethal outcome and never opens a frame of its own: the frame of the native {@code hurt}
 *     call is already open ({@link OmegaDefense#openNativeHit}), and the anchor is decided later by the final health write of
 *     that same frame. The damage this listener sees is still before the native armour, enchantment and absorption, so it is
 *     not a valid place to charge a prevention. Native player ordinary shares are completed inside the native Meka absorption
 *     pass, while other living entities apply their Omega ordinary shares here,</li>
 *     <li>{@link EntityTickEvent.Post}: the once-per-entity-tick shield regeneration and capacity clipping,</li>
 *     <li>{@link ServerStoppingEvent}: the transient per-entity state is dropped so nothing stale survives a server stop.</li>
 * </ul>
 *
 * <p>Everything here is server side only. The class never freezes a player out of a normal logout or dimension change: the
 * anchor removal path only reacts to the two destroying removal phases; normal lifecycle reasons pass.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class OmegaDefenseEvents {

    private OmegaDefenseEvents() {
    }

    /**
     * Runs one incoming hit through the Omega saving layers.
     *
     * <p>A hit that is fully paid for by the saving layers is cancelled with zero damage; a partially saved hit carries only its
     * residual into the native armour/absorption path. Lethality is deliberately not decided here: armour, enchantment, absorption
     * and the real health write happen after this event, and the anchor is offered at that final write instead.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity entity = event.getEntity();
        if (event.isCanceled() || entity.level() == null || entity.level().isClientSide()) {
            return;
        }
        float amount = event.getContainer().getNewDamage();
        if (!(amount > 0.0F) || !entity.isAlive()) {
            return;
        }
        float residual = OmegaDefense.absorbIncoming(entity, event.getSource(), amount);
        if (residual <= 0.0F) {
            //Every point was really absorbed by a paid layer: the native path has nothing left to apply
            event.getContainer().setNewDamage(0.0F);
            event.setCanceled(true);
            return;
        }
        if (residual < amount) {
            event.getContainer().setNewDamage(residual);
        }
    }

    /** Runs the once-per-entity-tick shield maintenance of every living entity that wears an Omega chest piece. */
    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof LivingEntity living) {
            OmegaDefense.tick(living);
        }
    }

    /** Validate before native death ticking and attribute clamping consume a raw field mutation. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onBeforeEntityTick(EntityTickEvent.Pre event) {
        if (event.getEntity() instanceof LivingEntity living && OmegaIntegrity.relevant(living)) {
            OmegaIntegrity.reconcile(living);
            living.getMaxHealth();
        }
    }

    /** Drops the transient per-entity state of a logging-out player so a later session starts clean. */
    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        OmegaDefense.forget(event.getEntity());
    }

    /** Drops the transient bookkeeping of a player that changed dimension; the persisted shield component stays on the chest. */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        OmegaDefense.forget(event.getEntity());
    }

    /** Drops every transient state when the server stops. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onServerStopping(ServerStoppingEvent event) {
        OmegaDefense.clearTransient();
    }
}
