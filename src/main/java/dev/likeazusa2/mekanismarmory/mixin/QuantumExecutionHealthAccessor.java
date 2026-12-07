package dev.likeazusa2.mekanismarmory.mixin;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Read access to the private native health data key of {@link LivingEntity}.
 *
 * <p>The Quantum Judgment Unit has to write the health slot of exactly one target directly (bypassing a {@code setHealth}
 * override of a subclass) and has to recognise that very slot again in the {@code SynchedEntityData#set} guard. Copying the
 * numeric id of the accessor would be a silent breakage after a data change; the accessor therefore exposes the real object.
 * Nothing but the identity of that accessor is used.
 *
 * <p>Because the interface would otherwise belong to the mixin package, it is a mixin itself and is merged into
 * {@link LivingEntity} like every other mixin of this mod.
 */
@Mixin(LivingEntity.class)
public interface QuantumExecutionHealthAccessor {

    /**
     * {@return the private native health data accessor of every living entity}.
     */
    @Accessor("DATA_HEALTH_ID")
    static EntityDataAccessor<Float> getHealthDataAccessor() {
        throw new AssertionError();
    }
}
