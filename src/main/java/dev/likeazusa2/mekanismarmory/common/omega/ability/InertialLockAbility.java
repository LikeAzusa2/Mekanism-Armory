package dev.likeazusa2.mekanismarmory.common.omega.ability;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import mekanism.api.gear.IModule;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Inertial Lock: paid knockback resistance and paid prevention of the Gravitational Confinement pull.
 *
 * <p>The unit is installed on the Omega leggings and works on the corresponding piece alone; no full set is required. The two
 * mechanisms are independent:
 *
 * <ul>
 *     <li><b>Knockback resistance</b> is applied inside the native {@link LivingKnockBackEvent}. The selected
 *     {@code resistance_percent} is removed from the event strength, so the ordinary vanilla
 *     {@link Attributes#KNOCKBACK_RESISTANCE} multiplication still runs afterwards and is never bypassed or replaced. The
 *     price is {@code ceil(100000 * selected / maximumSelectablePercentForInstalledCount)} J, which is exactly 100000 J at the
 *     default selection of every installed count. A payment is made only when the event actually carries positive knockback
 *     and the selected percentage removes a positive part of it. A disabled unit, an OFF selection, an unaffordable payment,
 *     a cancelled event, zero strength and a vanilla knockback resistance that already completely prevents the knockback all
 *     leave both the event and the energy container untouched.</li>
 *     <li><b>Pull prevention</b> is a separate {@code lock_pull} boolean. {@link #blockPull(LivingEntity, Vec3)} is the
 *     deliberately narrow hook called only immediately before the Gravitational Confinement pull applies its own push. It
 *     charges the full 100000 J tier once per actual, nonzero pull that it prevents, independently of the resistance
 *     percentage, including an OFF resistance selection. It does not freeze velocity in general and never touches ordinary
 *     movement, falling, flight or teleportation.</li>
 * </ul>
 *
 * <p>All payments go through the real native containers of {@link OmegaEnergy#pay(LivingEntity, EquipmentSlot, long, boolean)}
 * with the leggings as the origin slot. With an exact full Omega set the defense payment may share the cost in the native
 * fixed order; without a full set only the leggings are charged.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class InertialLockAbility {

    /** Full tier price of one prevented pull and of the resistance at the installed-count default. */
    public static final long FULL_PRICE = 100_000L;

    /** Maximum selectable resistance percentage by installed count: 50 for one, 75 for two, 100 for three. */
    private static final double[] MAXIMUM_PERCENT = {50.0D, 50.0D, 75.0D, 100.0D};

    private InertialLockAbility() {
    }

    /**
     * Applies the paid knockback reduction to one real native knockback.
     *
     * <p>The handler runs at {@link EventPriority#LOWEST} so it observes the final strength left by earlier listeners. It never
     * cancels the event and never writes the knockback resistance attribute; it only scales the event strength after a
     * successful payment. Vanilla then applies its own resistance multiplication as usual. If the native resistance already
     * leaves no knockback ({@code >= 1}), no payment is attempted.
     *
     * @param event native knockback event
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingKnockBack(LivingKnockBackEvent event) {
        if (event.isCanceled()) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (entity == null || entity.level().isClientSide() || entity.isRemoved()) {
            return;
        }
        double strength = event.getStrength();
        if (!Double.isFinite(strength) || strength <= 0.0D) {
            return;
        }
        //The native event runs before the vanilla resistance multiplication. A resistance of 1 or more already prevents all
        //of the knockback, so this unit must neither claim nor charge for a prevention that vanilla would do for free.
        if (entity.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE) >= 1.0D) {
            return;
        }
        Settings settings = settings(entity);
        if (settings == null || settings.percent() <= 0.0D) {
            return;
        }
        double prevented = strength * (settings.percent() / 100.0D);
        if (!Double.isFinite(prevented) || prevented <= 0.0D) {
            return;
        }
        if (!OmegaEnergy.pay(entity, EquipmentSlot.LEGS, settings.cost(), true)) {
            return;
        }
        //The native event stores strength as a float; the reduction itself is computed in double and written back exactly as
        //the event API expects.
        event.setStrength((float) Math.max(0.0D, strength - prevented));
    }

    /**
     * Blocks one identifiable Gravitational Confinement pull if the Inertial Lock unit was paid for it.
     *
     * <p>This method is intentionally not a general motion hook. The combat integration calls it only immediately before the
     * existing confinement pull applies its own {@code push}, and only for a living target of a paid, in-range confinement
     * tick. A positive result means the caller must skip that one push. The method never changes the target's velocity
     * itself, so normal movement, falling, flight and teleports remain untouched.
     *
     * @param entity target of the confinement pull
     * @param pull   pull vector that would have been pushed
     *
     * @return {@code true} only when a real, non-zero pull was prevented and exactly {@value #FULL_PRICE} J were paid
     */
    public static boolean blockPull(LivingEntity entity, Vec3 pull) {
        if (entity == null || entity.level().isClientSide() || entity.isRemoved() || pull == null) {
            return false;
        }
        if (!Double.isFinite(pull.x) || !Double.isFinite(pull.y) || !Double.isFinite(pull.z)
              || pull.lengthSqr() <= 0.0D) {
            //A zero or nonsensical pull is not an actual prevention and therefore costs nothing.
            return false;
        }
        Settings settings = settings(entity);
        if (settings == null || !settings.lockPull()) {
            return false;
        }
        //The pull lock has its own full-tier price and is deliberately independent of the resistance selection, including OFF.
        return OmegaEnergy.pay(entity, EquipmentSlot.LEGS, FULL_PRICE, true);
    }

    /**
     * {@return the price of the selected knockback resistance at the current installed count, in Joules, rounded up}.
     *
     * <p>The denominator is the largest percentage selectable with that many installed units, so every installed-count default
     * (50/1, 75/2, 100/3) costs exactly {@value #FULL_PRICE} J. Lower selections cost proportionally less; OFF costs nothing.
     *
     * @param installedCount number of installed Inertial Lock units
     * @param selectedPercent selected resistance percentage
     */
    public static long resistanceCost(int installedCount, double selectedPercent) {
        if (!Double.isFinite(selectedPercent) || selectedPercent <= 0.0D) {
            return 0L;
        }
        double maximum = maximumPercent(installedCount);
        if (maximum <= 0.0D) {
            return 0L;
        }
        //The configured selections are integral, but ceil keeps the documented formula exact for any future fractional tier.
        double exact = Math.ceil(FULL_PRICE * selectedPercent / maximum);
        if (exact <= 0.0D) {
            return 0L;
        }
        return exact >= FULL_PRICE ? FULL_PRICE : (long) exact;
    }

    /**
     * {@return the maximum resistance percentage selectable at an installed count}.
     *
     * @param installedCount installed unit count
     */
    public static double maximumPercent(int installedCount) {
        int count = Math.max(1, Math.min(Kind.INERTIAL_LOCK.maxStackSize(), installedCount));
        return MAXIMUM_PERCENT[count];
    }

    /**
     * Reads the installed module and its live selected values. Disabled or absent units produce {@code null}.
     */
    @Nullable
    private static Settings settings(LivingEntity entity) {
        IModule<OmegaModule> module = ArmoryOmegaModules.installed(entity, Kind.INERTIAL_LOCK);
        if (module == null || !module.isEnabled()) {
            return null;
        }
        int count = module.getInstalledCount();
        if (count <= 0 || count > Kind.INERTIAL_LOCK.maxStackSize()) {
            return null;
        }
        OmegaModule custom = module.getCustomInstance();
        if (custom == null) {
            return null;
        }
        double percent = custom.number("resistance_percent");
        if (!Double.isFinite(percent) || percent < 0.0D) {
            return null;
        }
        return new Settings(count, percent, resistanceCost(count, percent), custom.flag("lock_pull"));
    }

    private record Settings(int installedCount, double percent, long cost, boolean lockPull) {
    }
}
