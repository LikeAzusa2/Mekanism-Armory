package dev.likeazusa2.mekanismarmory.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Write access to the private native player-credit timer of {@link LivingEntity}.
 *
 * <p>The verdict confirms a death inside the native {@code die} method, which reads {@code lastHurtByPlayerTime} to decide
 * the kill credit, the loot luck and the experience of that death. The public {@code setLastHurtByPlayer} setter stores
 * {@code tickCount} in that field instead of the fixed native duration a real player hit writes, so the setter alone would
 * lose the credit of a target whose {@code tickCount} is below the native duration. This accessor writes the same value the
 * native hit path writes and nothing else; it is production access to an existing native field, not a test hook.
 */
@Mixin(LivingEntity.class)
public interface QuantumExecutionCreditAccessor {

    /**
     * Sets the native player-credit timer of this living entity.
     *
     * @param ticks remaining credit ticks, exactly as a native player hit stores them
     */
    @Accessor("lastHurtByPlayerTime")
    void setLastHurtByPlayerTime(int ticks);
}
