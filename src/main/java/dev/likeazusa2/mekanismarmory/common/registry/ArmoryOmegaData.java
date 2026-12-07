package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaShieldState;
import mekanism.common.registration.MekanismDeferredHolder;
import mekanism.common.registration.impl.DataComponentDeferredRegister;
import net.minecraft.core.component.DataComponentType;

/**
 * Native data component of the Omega singularity core shield.
 *
 * <p>The shield state is stored on the chest piece as one persisted and network synchronized native component, so the real pool
 * balances and the regeneration delay survive a save/load and are visible to the client. The register is the shared
 * {@link ArmoryGunData#DATA_COMPONENTS} register the mod constructor already attaches, so {@link #register()} only forces the
 * declaration of {@link #SHIELD} before that attachment runs.
 *
 * <p>The component uses the strict {@link OmegaShieldState#CODEC} and {@link OmegaShieldState#STREAM_CODEC}: a corrupt persisted
 * balance is reported as an error instead of being turned into plausible shield points. A missing component means
 * {@link OmegaShieldState#EMPTY}, which is the real zero/both-pools-empty state.
 */
public final class ArmoryOmegaData {

    /** Shared native data component register of the gun/armor state. */
    public static final DataComponentDeferredRegister DATA_COMPONENTS = ArmoryGunData.DATA_COMPONENTS;

    /** Persisted and synchronized shield state of the Omega chest piece; missing means {@link OmegaShieldState#EMPTY}. */
    public static final MekanismDeferredHolder<DataComponentType<?>, DataComponentType<OmegaShieldState>> SHIELD =
          DATA_COMPONENTS.simple("omega_shield", builder -> builder
                .persistent(OmegaShieldState.CODEC)
                .networkSynchronized(OmegaShieldState.STREAM_CODEC)
                .cacheEncoding());

    private ArmoryOmegaData() {
    }

    /** Forces the declaration of {@link #SHIELD} before the shared native component register is attached. */
    public static void register() {
        //Touch the holder so the field initializer runs before the shared register is attached to the mod bus.
        SHIELD.getId();
    }
}