package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.common.module.ChemicalSprayingUnit;
import dev.likeazusa2.mekanismarmory.common.module.KineticFiringUnit;
import dev.likeazusa2.mekanismarmory.common.module.LaserAmplificationUnit;
import dev.likeazusa2.mekanismarmory.common.module.RadiationProjectionUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunModules;
import java.util.ArrayList;
import java.util.List;
import mekanism.api.annotations.NothingNullByDefault;
import mekanism.api.gear.ICustomModule;
import mekanism.api.gear.IModule;
import mekanism.api.gear.IModuleContainer;
import mekanism.api.gear.IModuleHelper;
import mekanism.api.gear.ModuleData;
import net.minecraft.core.Holder;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * Static read accessor of the effective, currently installed and enabled Meka-Rifle unit values.
 *
 * <p>Every getter returns the value of the unit as it is configured <em>right now</em> on the given stack. A unit that is
 * missing, disabled, or installed on a different stack contributes its inert value: a missing or disabled unit yields tier
 * {@code 0} and every tuning getter yields its zero. Every read resolves the installed module through the native helper and
 * module container on each call, never a cached instance, so a Module Tweaker change or a container replacement is observed
 * immediately.
 *
 * <p>The mode availability helpers combine those values into the set of firing modes the rifle can actually use:
 * <ul>
 *     <li>{@link GunMode#LASER} is always available (it is the built-in mode),</li>
 *     <li>{@link GunMode#RADIATION} needs a positive radiation dose,</li>
 *     <li>{@link GunMode#NORMAL}, {@link GunMode#ARMOR_PIERCING} and {@link GunMode#EXPLOSIVE} need an installed kinetic unit,</li>
 *     <li>{@link GunMode#ACID} needs a positive acid damage or acid armor reduction.</li>
 * </ul>
 */
@NothingNullByDefault
public final class GunModules {

    private GunModules() {
    }

    // ---- Generic native lookups ----

    /**
     * {@return the installed and enabled module of the given type, or {@code null}}
     *
     * @param stack  rifle stack
     * @param holder module holder
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public static <MODULE extends ICustomModule<MODULE>> IModule<MODULE> getEnabledModule(ItemStack stack,
          Holder<ModuleData<?>> holder) {
        IModuleContainer container = IModuleHelper.INSTANCE.getModuleContainer(stack);
        return container == null ? null : (IModule<MODULE>) container.getIfEnabled(holder);
    }

    /**
     * {@return the installed module of the given type regardless of its enabled state, or {@code null}}
     *
     * @param stack  rifle stack
     * @param holder module holder
     */
    @Nullable
    public static <MODULE extends ICustomModule<MODULE>> IModule<MODULE> getModule(ItemStack stack,
          Holder<ModuleData<?>> holder) {
        IModuleContainer container = IModuleHelper.INSTANCE.getModuleContainer(stack);
        return container == null ? null : container.getUnchecked(holder);
    }

    /**
     * {@return the enabled laser amplification unit, or {@code null}}
     *
     * @param stack rifle stack
     */
    @Nullable
    public static IModule<LaserAmplificationUnit> laserModule(ItemStack stack) {
        return IModuleHelper.INSTANCE.getIfEnabled(stack, ArmoryGunModules.LASER_AMPLIFICATION_UNIT);
    }

    /**
     * {@return the enabled radiation projection unit, or {@code null}}
     *
     * @param stack rifle stack
     */
    @Nullable
    public static IModule<RadiationProjectionUnit> radiationModule(ItemStack stack) {
        return IModuleHelper.INSTANCE.getIfEnabled(stack, ArmoryGunModules.RADIATION_PROJECTION_UNIT);
    }

    /**
     * {@return the enabled kinetic firing unit, or {@code null}}
     *
     * @param stack rifle stack
     */
    @Nullable
    public static IModule<KineticFiringUnit> kineticModule(ItemStack stack) {
        return IModuleHelper.INSTANCE.getIfEnabled(stack, ArmoryGunModules.KINETIC_FIRING_UNIT);
    }

    /**
     * {@return the enabled chemical spraying unit, or {@code null}}
     *
     * @param stack rifle stack
     */
    @Nullable
    public static IModule<ChemicalSprayingUnit> acidModule(ItemStack stack) {
        return IModuleHelper.INSTANCE.getIfEnabled(stack, ArmoryGunModules.CHEMICAL_SPRAYING_UNIT);
    }

    // ---- Effective values ----

    /**
     * {@return the selected bonus laser damage, or {@code 0} when the laser amplification unit is missing or disabled}
     *
     * @param stack rifle stack
     */
    public static int laserBonus(ItemStack stack) {
        IModule<LaserAmplificationUnit> module = laserModule(stack);
        return module == null ? 0 : module.getCustomInstance().getBonusDamage().getDamage();
    }

    /**
     * {@return the selected radiation beam dose in mSv, or {@code 0} when the radiation projection unit is missing or disabled}
     *
     * @param stack rifle stack
     */
    public static int radiationDoseMillisieverts(ItemStack stack) {
        IModule<RadiationProjectionUnit> module = radiationModule(stack);
        return module == null ? 0 : module.getCustomInstance().getDose().getMillisieverts();
    }

    /**
     * {@return the kinetic unit tier (1..3), or {@code 0} when the kinetic firing unit is missing or disabled}
     *
     * @param stack rifle stack
     */
    public static int kineticTier(ItemStack stack) {
        IModule<KineticFiringUnit> module = kineticModule(stack);
        return module == null ? 0 : KineticFiringUnit.tier(module);
    }

    /**
     * {@return the configured kinetic shot interval in ticks, or the fallback {@code 10} when the kinetic unit is missing or
     * disabled}
     *
     * @param stack rifle stack
     */
    public static int kineticInterval(ItemStack stack) {
        IModule<KineticFiringUnit> module = kineticModule(stack);
        return module == null ? KineticFiringUnit.FALLBACK_INTERVAL_TICKS : KineticFiringUnit.interval(module);
    }

    public static int kineticIntervalUnits(ItemStack stack) {
        IModule<KineticFiringUnit> module = kineticModule(stack);
        return module == null ? 30 : module.getCustomInstance().getShotInterval().getIntervalUnits();
    }

    /**
     * {@return the configured armor penetration fraction in {@code [0, 1]}, or {@code 0} when the kinetic unit is missing or
     * disabled}
     *
     * @param stack rifle stack
     */
    public static double penetration(ItemStack stack) {
        IModule<KineticFiringUnit> module = kineticModule(stack);
        return module == null ? 0.0D : KineticFiringUnit.configuredPenetrationFraction(module);
    }

    /**
     * {@return the configured explosive blast radius in blocks, or {@code 0} when the kinetic unit is missing or disabled}
     *
     * @param stack rifle stack
     */
    public static int blastRadius(ItemStack stack) {
        IModule<KineticFiringUnit> module = kineticModule(stack);
        return module == null ? 0 : KineticFiringUnit.configuredBlastRadius(module);
    }

    /**
     * {@return the chemical spraying unit tier (1..3), or {@code 0} when the chemical spraying unit is missing or disabled}
     *
     * @param stack rifle stack
     */
    public static int acidTier(ItemStack stack) {
        IModule<ChemicalSprayingUnit> module = acidModule(stack);
        return module == null ? 0 : ChemicalSprayingUnit.tier(module);
    }

    /**
     * {@return the configured acid direct damage, or {@code 0} when the chemical spraying unit is missing or disabled}
     *
     * @param stack rifle stack
     */
    public static int acidDamage(ItemStack stack) {
        IModule<ChemicalSprayingUnit> module = acidModule(stack);
        return module == null ? 0 : ChemicalSprayingUnit.configuredDamage(module);
    }

    /**
     * {@return the configured acid armor reduction in armor points, or {@code 0} when the chemical spraying unit is missing or
     * disabled}
     *
     * @param stack rifle stack
     */
    public static int acidArmorReduction(ItemStack stack) {
        IModule<ChemicalSprayingUnit> module = acidModule(stack);
        return module == null ? 0 : ChemicalSprayingUnit.configuredArmorReduction(module);
    }

    public static int acidBurnDamage(ItemStack stack) {
        IModule<ChemicalSprayingUnit> module = acidModule(stack);
        return module == null || !ChemicalSprayingUnit.burnEnabled(module) ? 0
              : ChemicalSprayingUnit.configuredBurnDamage(module);
    }

    /**
     * {@return the configured acid spray range in blocks, or {@code 0} when the chemical spraying unit is missing or disabled}
     *
     * @param stack rifle stack
     */
    public static int acidRange(ItemStack stack) {
        IModule<ChemicalSprayingUnit> module = acidModule(stack);
        return module == null ? 0 : ChemicalSprayingUnit.configuredRange(module);
    }

    // ---- Mode availability ----

    /**
     * {@return whether the given mode can currently be selected on the stack}
     *
     * @param stack rifle stack
     * @param mode  mode to test
     */
    public static boolean isModeAvailable(ItemStack stack, GunMode mode) {
        if (mode == null) return false;
        // This is also called by the HUD and the trigger every tick. Read only the requested
        // unit. Keep the full, ordered list for actual wheel/cycle requests.
        return switch (mode) {
            case LASER -> true;
            case RADIATION -> radiationDoseMillisieverts(stack) > 0;
            case NORMAL, ARMOR_PIERCING, EXPLOSIVE -> kineticTier(stack) > 0;
            case ACID -> {
                var module = acidModule(stack);
                yield module != null && module.getCustomInstance().hasConfiguredEffect(module.getInstalledCount());
            }
        };
    }

    /**
     * {@return the currently selectable modes of the stack, in the fixed {@link GunMode} declaration order}
     *
     * <p>{@link GunMode#LASER} is always present. A mode whose unit is missing, disabled or tuned to its inert value is
     * filtered out, so the native radial menu and the native mode cycle only offer modes the rifle can actually fire.
     *
     * @param stack rifle stack
     */
    public static List<GunMode> availableModes(ItemStack stack) {
        GunMode[] values = GunMode.values();
        List<GunMode> modes = new ArrayList<>(values.length);
        boolean kinetic = kineticTier(stack) > 0;
        for (GunMode mode : values) {
            if (KineticFiringUnit.isKineticMode(mode) ? kinetic : isModeAvailable(stack, mode)) {
                modes.add(mode);
            }
        }
        return modes;
    }
}
