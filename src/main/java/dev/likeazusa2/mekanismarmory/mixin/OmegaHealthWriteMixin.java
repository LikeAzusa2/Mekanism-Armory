package dev.likeazusa2.mekanismarmory.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.likeazusa2.mekanismarmory.common.omega.defense.OmegaDefense;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Health-write decision of one {@code setHealth} call.
 *
 * <p>The Omega defense has to see the exact value that is about to reach the health slot, because that is the first point where
 * the real post-armour, post-enchantment and post-absorption result of a native hit is known. Three distinct cases are handled
 * by {@link OmegaDefense#handleHealthWrite}:
 * <ul>
 *     <li>a <b>lethal</b> write ({@code requested <= 0}) is offered to the frame's anchor; a prevention restores the exact
 *     pre-hit health and refuses the write, so the hit never reaches zero and {@code die} is never entered,</li>
 *     <li>a nonlethal write made by the native {@code actuallyHurt} is passed through untouched: the cap/phase/shield/ordinary
 *     layers already ran on the incoming damage and must never be applied a second time,</li>
 *     <li>a nonlethal <b>direct</b> write from outside the native damage path is partly isolated by the selected
 *     {@code phase_direct} fraction at its finite per-point price, and the write is rewritten to the remaining reduction.</li>
 * </ul>
 *
 * <p>Nothing here touches the maximum-health attribute or the invulnerability fields, so neither a direct write nor a refused
 * anchor payment can create an attribute mutation or an i-frame window. The guard's own restoration writes health through
 * {@link OmegaDefense#writeHealthDurably}, which bypasses this wrapper.
 */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class OmegaHealthWriteMixin {

    @WrapMethod(method = "setHealth(F)V")
    private void mekanismarmory$decideHealthWrite(float requested, Operation<Void> original) {
        LivingEntity self = (LivingEntity) (Object) this;
        OmegaDefense.HealthWrite decision = OmegaDefense.handleHealthWrite(self, requested);
        if (decision.prevented()) {
            return;
        }
        OmegaDefense.enterApprovedHealthWrite(self);
        try { original.call(decision.requested()); } finally { OmegaDefense.exitApprovedHealthWrite(); }
    }
}
