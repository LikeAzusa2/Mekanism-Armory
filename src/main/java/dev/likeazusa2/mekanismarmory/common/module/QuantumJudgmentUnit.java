package dev.likeazusa2.mekanismarmory.common.module;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import mekanism.api.annotations.ParametersAreNotNullByDefault;
import mekanism.api.gear.ICustomModule;
import mekanism.api.gear.IModule;
import mekanism.api.gear.config.ModuleConfig;
import net.minecraft.resources.ResourceLocation;

/**
 * Quantum Judgment Unit: charges the Atomic Edge for {@value #CHARGE_TICKS} ticks and then releases one short verdict cone.
 *
 * <h2>Configuration</h2>
 * This unit has no multiplier and no numeric tuning: its whole strength is fixed by the constants below, so the installed
 * module only carries the native {@link ModuleConfig#ENABLED_KEY enabled} switch and the three target category filters. All
 * four are ordinary native Mekanism configs, which means native save data, native network synchronization and per weapon
 * isolation are all provided by Mekanism itself.
 *
 * <p>The verdict is the only active ability of this unit: a completed charge always releases exactly this cone, and a
 * disabled unit never starts a charge at all.
 *
 * <h2>Cost</h2>
 * Every completed verdict with at least one confirmed death costs exactly {@value #ENERGY_COST} Joules, prepaid as a whole
 * before any target is touched. The verdict price never depends on the number of targets or their health.
 *
 * <p>This class is a pure description of the fixed configuration. The charge lifecycle, the targeting, the payment and the
 * native deaths live in {@link dev.likeazusa2.mekanismarmory.common.combat.ActiveAbilityRouter},
 * {@link dev.likeazusa2.mekanismarmory.common.combat.QuantumJudgmentCombat} and
 * {@link dev.likeazusa2.mekanismarmory.common.combat.QuantumExecutionDeathLogic}; this class holds no ticking or event behaviour.
 */
@ParametersAreNotNullByDefault
public class QuantumJudgmentUnit implements ICustomModule<QuantumJudgmentUnit> {

    /**
     * Maximum number of units that can be installed. One unit already provides the complete, fixed effect.
     */
    public static final int MAX_STACK_SIZE = 1;

    /**
     * Charge time of one release in ticks. Holding the use button longer never repeats the release; releasing earlier simply
     * ends the charge without a cost, a cooldown or an effect.
     */
    public static final int CHARGE_TICKS = 20;

    /**
     * Native item cooldown applied after a release that really killed at least one target, in ticks.
     */
    public static final int COOLDOWN_TICKS = 60;

    /**
     * Fixed energy price of one Quantum Judgment release in Joules. It is prepaid as a whole and is independent of the number
     * of targets.
     */
    public static final long ENERGY_COST = 256_000_000L;

    /**
     * Range of the verdict cone in blocks, measured from the eye position to the nearest real contact point of the target's
     * hitbox (or of one of its real parts). The multipart parent box is never used as an attack surface.
     */
    public static final double RANGE = 3.0D;

    /**
     * Maximum number of targets of one release.
     */
    public static final int MAX_TARGETS = 12;

    /**
     * Half angle of the verdict cone in degrees around the look direction.
     */
    public static final double CONE_HALF_ANGLE_DEGREES = 58.0D;

    /**
     * Upper bound of the native use duration of the charge, exactly like a bow. The value only defines the maximum hold time;
     * the verdict is released by the player stopping the use, not by reaching the duration.
     */
    public static final int USE_DURATION = 72_000;

    /**
     * Native Module Tweaker config enabling hostile targets of the verdict.
     */
    public static final ResourceLocation TARGET_HOSTILE = MekanismArmory.id("target_hostile");

    /**
     * Native Module Tweaker config enabling neutral targets of the verdict. A player is always neutral in this classification.
     */
    public static final ResourceLocation TARGET_NEUTRAL = MekanismArmory.id("target_neutral");

    /**
     * Native Module Tweaker config enabling friendly targets of the verdict.
     */
    public static final ResourceLocation TARGET_FRIENDLY = MekanismArmory.id("target_friendly");

    /**
     * Whether hostile targets are included, bound to this installed module instance.
     */
    private final boolean targetsHostile;

    /**
     * Whether neutral targets are included, bound to this installed module instance.
     */
    private final boolean targetsNeutral;

    /**
     * Whether friendly targets are included, bound to this installed module instance.
     */
    private final boolean targetsFriendly;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced, so every read below observes the current
     * native module tweaker state without any static cache, while stacks with different configs stay independent.
     *
     * @param module installed module whose current configs supply the three filters
     */
    public QuantumJudgmentUnit(IModule<QuantumJudgmentUnit> module) {
        this.targetsHostile = booleanDefault(module, TARGET_HOSTILE, true);
        this.targetsNeutral = booleanDefault(module, TARGET_NEUTRAL, false);
        this.targetsFriendly = booleanDefault(module, TARGET_FRIENDLY, false);
    }

    /**
     * {@return whether hostile targets are included by this installed module instance}
     */
    public boolean targetsHostile() {
        return targetsHostile;
    }

    /**
     * {@return whether neutral targets are included by this installed module instance}
     */
    public boolean targetsNeutral() {
        return targetsNeutral;
    }

    /**
     * {@return whether friendly targets are included by this installed module instance}
     */
    public boolean targetsFriendly() {
        return targetsFriendly;
    }

    /**
     * Reads one boolean config with its native default. A missing config can only occur before native defaults are applied,
     * which is exactly the default the native registration uses.
     */
    private static boolean booleanDefault(IModule<QuantumJudgmentUnit> module, ResourceLocation name, boolean defaultValue) {
        ModuleConfig<Boolean> config = module.getConfig(name);
        return config == null ? defaultValue : config.get();
    }
}
