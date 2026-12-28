package dev.likeazusa2.mekanismarmory.common.omega.defense;

import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaShieldState;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import mekanism.api.gear.IModule;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Persisted shield pools of the Omega singularity core.
 *
 * <p>Two independent pools live in {@link OmegaShieldState} on the chest piece: the module pool (Event Horizon Unit, capacity
 * {@code 500/1000/2000} by the {@code shield_capacity} selection) and the core pool (capacity {@value OmegaDefense#CORE_CAPACITY},
 * only on an exact full set). Both start at zero and are only ever filled by the paid regeneration below, so a fresh piece,
 * a reinstall and a repair never hand out a free fill.
 *
 * <h2>Spending</h2>
 * One shield point absorbs one point of damage. A hit spends the <b>core pool first</b> and the module pool only for the damage
 * the core could not cover; spending either pool is a valid damage, which sets the {@value OmegaDefense#SHIELD_RECOVERY_DELAY}
 * tick recovery delay. A disabled module suspends its pool entirely (no spend, no regen) but keeps the stored balance, and a
 * worn set that is not the exact four Omega pieces suspends the core pool the same way instead of deleting it.
 *
 * <h2>Reinstallation, removal and count reduction</h2>
 * The stored balances are clipped to the capacity that really exists now: the module capacity follows the installed count and
 * its {@code shield_capacity} selection, so removing units or the whole module drops the part of the balance the smaller
 * capacity cannot hold. Clipping never raises a balance, so re-installing units afterwards does not refill anything.
 *
 * <h2>Regeneration</h2>
 * While the recovery delay is positive it only counts down. Once it is zero, one combined shield point per tick is bought at
 * {@value OmegaDefense#SHIELD_REGEN_ENERGY_PER_POINT} J from the chest defense share. The point fills the <b>module pool first</b>
 * and only then the core pool, and the fee is paid only for a point that is really gained.
 */
final class ShieldPools {

    private static final String SHIELD_CAPACITY = "shield_capacity";

    private ShieldPools() {
    }

    /** {@return the module pool capacity from the enabled Event Horizon Unit, or 0}. */
    static double moduleCapacity(LivingEntity entity) {
        double capacity = OmegaDefense.number(entity, Kind.EVENT_HORIZON, SHIELD_CAPACITY);
        return capacity > 0.0D && Double.isFinite(capacity) ? capacity : 0.0D;
    }

    /** {@return the core pool capacity (only on an exact worn full set), or 0}. */
    static double coreCapacity(LivingEntity entity) {
        return entity != null && OmegaArmorItem.fullSet(entity) ? OmegaDefense.CORE_CAPACITY : 0.0D;
    }

    private static double installedModuleCapacity(IModule<OmegaModule> installed) {
        if (installed == null) {
            return 0.0D;
        }
        if (installed.isEnabled()) return installed.getCustomInstance().number(SHIELD_CAPACITY);
        //The stored balance is clipped to the selected capacity of the units that are still installed, never to the enabled state:
        //switching the unit off only suspends its pool and must keep the stored points for the moment it is switched on again
        var config = installed.getConfig(OmegaModule.SHIELD_CAPACITY);
        if (config == null) {
            return 0.0D;
        }
        double selected = OmegaModule.numberValue(config);
        int count = Math.max(1, Math.min(Kind.EVENT_HORIZON.maxStackSize(), installed.getInstalledCount()));
        double allowed = switch (count) {
            case 1 -> 500.0D;
            case 2 -> 1_000.0D;
            default -> 2_000.0D;
        };
        if (!(selected > 0.0D) || !Double.isFinite(selected)) {
            return 0.0D;
        }
        return Math.min(selected, allowed);
    }

    /**
     * {@return the shield balances this wearer can really use right now}.
     *
     * <p>Each pool is clipped to its current capacity, so a stored balance that outlived a unit removal can never be spent above
     * the capacity the module now has.
     */
    static OmegaShieldState usable(LivingEntity entity) {
        OmegaShieldState state = OmegaDefense.shieldState(entity);
        return clip(state, moduleCapacity(entity), coreCapacity(entity));
    }

    /**
     * Applies the shield pools to the damage that reaches this layer.
     *
     * <p>The pools are stored points, not a fuel: they are spent for exactly the damage they still hold and never draw engine
     * energy, so the shared budget of the hit does not change here.
     *
     * @param entity wearer
     * @param amount damage that reaches this layer
     *
     * @return the damage left after the pools
     */
    static float absorb(LivingEntity entity, float amount) {
        if (amount <= 0.0F) {
            return amount;
        }
        OmegaShieldState state = clipToCapacity(entity, OmegaDefense.shieldState(entity));
        double remaining = amount;
        //Core first: the singularity core is the inner shell, the module field only covers what the core cannot
        double fromCore = Math.min(Math.min(state.core(), coreCapacity(entity)), remaining);
        remaining -= fromCore;
        double fromModule = Math.min(Math.min(state.module(), moduleCapacity(entity)), remaining);
        remaining -= fromModule;
        if (fromCore > 0.0D || fromModule > 0.0D) {
            OmegaShieldState updated = new OmegaShieldState(state.module() - fromModule, state.core() - fromCore,
                  OmegaDefense.SHIELD_RECOVERY_DELAY);
            OmegaDefense.writeShield(entity, updated);
            if (updated.core() == 0 && updated.module() == 0) ArmorySounds.alarm(entity, ArmorySounds.OMEGA_SHIELD_BREAK);
        }
        return (float) Math.max(0.0D, remaining);
    }

    /** {@return the residual after the shield pools without spending}. */
    static float simulate(LivingEntity entity, float amount) {
        if (amount <= 0.0F) {
            return amount;
        }
        OmegaShieldState state = usable(entity);
        double remaining = amount;
        remaining -= Math.min(state.core(), remaining);
        if (remaining > 0.0D) {
            remaining -= Math.min(state.module(), remaining);
        }
        return (float) Math.max(0.0D, remaining);
    }

    /**
     * Runs one tick of regeneration and clipping for this wearer.
     *
     * @param entity wearer with an Omega chest piece
     * @param state stored balances from this tick's chest piece
     *
     * @return the shield state that must be persisted for this tick
     */
    static OmegaShieldState tick(LivingEntity entity, OmegaShieldState state) {
        var installed = ArmoryOmegaModules.installed(entity, Kind.EVENT_HORIZON);
        double storedCap = installedModuleCapacity(installed);
        OmegaShieldState clipped = clip(state, storedCap, OmegaDefense.CORE_CAPACITY);
        if (clipped.recoveryDelay() > 0) {
            //A valid damage was taken less than the delay ago: only count the delay down
            return clipped.withRecoveryDelay(clipped.recoveryDelay() - 1);
        }
        //Module first: the Event Horizon field is refilled before the interior core
        double moduleCap = installed != null && installed.isEnabled() ? storedCap : 0.0D;
        double coreCap = coreCapacity(entity);
        double moduleGain = Math.min(1D, Math.max(0D, moduleCap - clipped.module()));
        double coreGain = Math.min(1D - moduleGain, Math.max(0D, coreCap - clipped.core()));
        double gain = moduleGain + coreGain;
        if (gain <= 0) {
            return clipped;
        }
        //The fee is owed only for the single point that is really gained this tick
        if (!OmegaEnergy.pay(entity, EquipmentSlot.CHEST, (long) Math.ceil(gain * OmegaDefense.SHIELD_REGEN_ENERGY_PER_POINT), true)) {
            return clipped;
        }
        return new OmegaShieldState(clipped.module() + moduleGain, clipped.core() + coreGain, 0);
    }

    /** {@return {@code state} clipped to the given capacities, never raising a balance}. */
    private static OmegaShieldState clip(OmegaShieldState state, double moduleCap, double coreCap) {
        double module = Math.min(Math.max(0.0D, state.module()), Math.max(0.0D, moduleCap));
        double core = Math.min(Math.max(0.0D, state.core()), Math.max(0.0D, coreCap));
        if (module == state.module() && core == state.core()) {
            return state;
        }
        return new OmegaShieldState(module, core, state.recoveryDelay());
    }

    /**
     * Clips the stored balances to the capacities that exist now.
     *
     * @param entity wearer
     * @param state  stored state
     */
    static OmegaShieldState clipToCapacity(LivingEntity entity, OmegaShieldState state) {
        var installed = ArmoryOmegaModules.installed(entity, Kind.EVENT_HORIZON);
        return clip(state, installedModuleCapacity(installed), OmegaDefense.CORE_CAPACITY);
    }

    /** {@return the chest item that carries the pools, or an empty stack}. */
    static ItemStack carrier(LivingEntity entity) {
        return entity.getItemBySlot(EquipmentSlot.CHEST);
    }
}
