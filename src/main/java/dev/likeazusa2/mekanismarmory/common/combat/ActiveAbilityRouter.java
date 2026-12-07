package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.QuantumJudgmentUnit;
import java.util.Objects;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;

/**
 * Single entry point of the four native Atomic Edge use hooks.
 *
 * <h2>Routing</h2>
 * The only active ability of the Atomic Edge is the Quantum Judgment verdict, owned by the Quantum Judgment Unit. Without an
 * installed and <b>enabled</b> quantum unit the four hooks never start a charge and answer {@code pass}, so a bare or disabled
 * weapon keeps its ordinary sword behaviour exactly as before. There is no other ability and no fallback: a disabled unit
 * simply does not charge.
 *
 * <h2>Charge</h2>
 * A started charge pins the exact sword stack, the exact server player instance, the exact level and the enabled config of the
 * quantum unit (see {@link QuantumJudgmentCombat.Session}). The native item use duration only bounds the maximum hold time - the
 * release happens when the player stops using the stack, exactly like a bow. The pose is the native bow pose while the sword
 * stays a sword: no shield, no block. No custom keybind and no custom packet is involved.
 */
public final class ActiveAbilityRouter {

    private ActiveAbilityRouter() {
    }

    /**
     * Starts the native use of the Atomic Edge. Called by {@code AtomicEdgeItem#use(Level, Player, InteractionHand)}.
     *
     * @param level  level of the player
     * @param player using player
     * @param hand   used hand
     *
     * @return a consumed result when a charge started, {@code pass} otherwise
     */
    public static InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        Objects.requireNonNull(level, "Level cannot be null");
        Objects.requireNonNull(player, "Player cannot be null");
        Objects.requireNonNull(hand, "Hand cannot be null");
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.getItem() instanceof AtomicEdgeItem) || hand != InteractionHand.MAIN_HAND) {
            return InteractionResultHolder.pass(stack);
        }
        if (QuantumJudgmentCombat.configuredUnit(stack) == null || !canUse(player, stack)) {
            //No installed and enabled quantum unit, or the current state does not allow a charge: no fallback ability
            return InteractionResultHolder.pass(stack);
        }
        if (level.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
            //The client only starts the local use; the server session is opened by the canonical server start below
            player.startUsingItem(hand);
            return InteractionResultHolder.consume(stack);
        }
        if (!QuantumJudgmentCombat.startCharge(serverPlayer, stack)) {
            return InteractionResultHolder.pass(stack);
        }
        serverPlayer.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    /**
     * Ends a started charge. Called by {@code AtomicEdgeItem#releaseUsing(ItemStack, Level, LivingEntity, int)}.
     *
     * <p>A release only does something for an exact {@link ServerPlayer} with a pinned session; anything else consumes the
     * release silently, without a fallback.
     *
     * @param stack             used stack
     * @param level             level of the user
     * @param entity            user that stopped using the stack
     * @param remainingUseTicks remaining use ticks of the native use
     */
    public static void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int remainingUseTicks) {
        if (level == null || level.isClientSide()) {
            return;
        }
        if (entity instanceof ServerPlayer player && QuantumJudgmentCombat.hasPinnedSession(player)) {
            //The actual native remaining use ticks are forwarded unchanged
            QuantumJudgmentCombat.releaseCharge(player, remainingUseTicks);
        }
        //A weapon without a pinned session has nothing to release and never falls back into another ability
    }

    /**
     * Native maximum use duration. Called by {@code AtomicEdgeItem#getUseDuration(ItemStack, LivingEntity)}.
     *
     * @param stack  used stack
     * @param entity user of the stack
     *
     * @return the fixed use duration of the charge
     */
    public static int getUseDuration(ItemStack stack, LivingEntity entity) {
        return QuantumJudgmentUnit.USE_DURATION;
    }

    /**
     * Native use animation. Called by {@code AtomicEdgeItem#getUseAnimation(ItemStack)}.
     *
     * @param stack used stack
     *
     * @return the native bow pose for the Atomic Edge, {@code NONE} otherwise
     */
    public static UseAnim getUseAnimation(ItemStack stack) {
        return stack != null && stack.getItem() instanceof AtomicEdgeItem ? UseAnim.BOW : UseAnim.NONE;
    }

    /**
     * {@return whether a charge may start for this player and this stack at all}.
     */
    private static boolean canUse(Player player, ItemStack stack) {
        if (!(stack.getItem() instanceof AtomicEdgeItem)) {
            return false;
        }
        if (player.isSpectator() || !player.isAlive() || player.isDeadOrDying()) {
            return false;
        }
        if (player.getMainHandItem() != stack) {
            return false;
        }
        return !player.getCooldowns().isOnCooldown(stack.getItem());
    }
}
