package dev.likeazusa2.mekanismarmory.mixin;

import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Read access to the private native spawn protection timer of {@link ServerPlayer}.
 *
 * <p>{@code ServerPlayer#isInvulnerableTo} only covers the inherited entity invulnerability and a dimension change, not the
 * spawn invulnerability, which the native hurt method checks separately through this private field. The verdict reads the
 * field instead of probing with a real {@code hurt} call, so deciding whether a player may be opposed never damages,
 * animates or otherwise mutates that player.
 */
@Mixin(ServerPlayer.class)
public interface QuantumExecutionSpawnAccessor {

    /**
     * {@return the remaining native spawn invulnerability ticks of this player}.
     */
    @Accessor("spawnInvulnerableTime")
    int getSpawnInvulnerableTime();
}
