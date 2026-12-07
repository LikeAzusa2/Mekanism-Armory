package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.combat.AdvancedEnergy;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import io.netty.buffer.ByteBuf;
import java.util.Locale;
import java.util.function.IntFunction;
import mekanism.api.annotations.ParametersAreNotNullByDefault;
import mekanism.api.gear.ICustomModule;
import mekanism.api.gear.IModule;
import mekanism.api.gear.ModuleData;
import mekanism.api.gear.config.ModuleBooleanConfig;
import mekanism.api.gear.config.ModuleConfig;
import mekanism.api.gear.config.ModuleEnumConfig;
import mekanism.api.text.IHasTextComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.ByIdMap;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.ItemAttributeModifierEvent;

/**
 * Temporal Overdrive Unit: raises the attack speed of the Atomic Edge and lets one direct primary melee hit pass the regular
 * hurt invulnerability window of its target.
 *
 * <p>An attack does not have to be fully charged: the actual {@code Player#attack} path can hit with any remaining cooldown,
 * and vanilla scales the damage of such a partial swing. The unit therefore applies to partial swings too, so a weapon with a
 * high added attack speed stays usable while the target is still inside its hurt invulnerability window; the native damage
 * scaling of the partial swing is never touched.
 *
 * <p>The attack speed bonus is a live item attribute modifier, so it only exists while this unit is enabled, installed and
 * the weapon can actually pay for one use. It is never written into the entity or the stack permanently, and a unit that is
 * disabled, has no selected attack speed and no bypass or is short on energy leaves the native 1.6 attack speed untouched.
 * The hurt invulnerability bypass is limited to the single recorded direct primary hit of the same attack and is restored
 * immediately afterwards, so no other attack, sweep victim, projectile, mob or secondary effect of the same or a later tick
 * inherits it; absolute invulnerability, PvP protection, shield blocks and damage cancellation keep working exactly like
 * vanilla.
 *
 * <p>The installed unit count sets the base tier while the native module tweaker configs select the absolute added attack
 * speed and switch the hurt invulnerability bypass independently. The selected values are the actual effects. The
 * configured selections are bound immutably when Mekanism constructs the custom instance for a concrete installed module,
 * and native {@code Module} rebuilds that instance whenever a config is replaced, so the next attribute query observes a
 * tweaker change without any static cache.
 *
 * <p>{@link #ATTACK_SPEED_BONUS} selects the absolute added attack speed, using the sparse choices ({@code 0, 0.8, 1.6, 2.4,
 * 3.0}), bounded by the installed count (up to 0.8/1.6/3.0) and defaulting to that count's existing maximum, and {@link #BYPASS_HURT_INTERVAL}
 * independently switches the invulnerability bypass on or off (default on). The selectable subset is derived by scanning the
 * numeric cap instead of assuming a fixed step. Both effects are priced together as
 * {@code ceil(base * max(speed / maxSpeed, bypass ? 1 : 0))}, where {@code base} is the old full-power tier cost, so a
 * speed-only weapon without the bypass pays only for its speed, a bypass-only weapon without added speed still pays the
 * complete tier price for the bypass, and switching both off makes the unit completely free and inactive. A default weapon
 * keeps exactly the old tier energy, while the three-unit default speed is the new +3.0 maximum.
 */
@ParametersAreNotNullByDefault
public class TemporalOverdriveUnit implements ICustomModule<TemporalOverdriveUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 3;

    /**
     * Native Module Tweaker config selecting the absolute added attack speed. Bounded by the installed count.
     */
    public static final ResourceLocation ATTACK_SPEED_BONUS = MekanismArmory.id("attack_speed_bonus");

    /**
     * Native Module Tweaker boolean config switching the hurt invulnerability bypass.
     */
    public static final ResourceLocation BYPASS_HURT_INTERVAL = MekanismArmory.id("bypass_hurt_interval");

    /**
     * Added attack speed, in tenths, for 1, 2 and 3 installed units at the default full tier. The Atomic Edge fights at 1.6, so the maximum is
     * 4.6.
     */
    private static final int[] ATTACK_SPEED_CAP_TENTHS = {8, 16, 30};

    /**
     * Energy consumed per successful primary hit by 1, 2 and 3 installed units at the default full tier.
     */
    private static final long[] ENERGY_COST = {80_000L, 160_000L, 240_000L};

    /**
     * Attack speed selection bound to the installed module instance, already clamped to the cap of the installed count.
     */
    private final AttackSpeedBonus attackSpeedBonus;

    /**
     * Whether the hurt invulnerability bypass is enabled on this installed module instance.
     */
    private final boolean bypassHurtInterval;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced, which keeps the bound configs in sync
     * with the native module tweaker without a shared static cache.
     *
     * @param module installed module whose current configs supply the absolute attack speed and the bypass switch
     */
    public TemporalOverdriveUnit(IModule<TemporalOverdriveUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<AttackSpeedBonus> speedConfig = module.getConfig(ATTACK_SPEED_BONUS);
        this.attackSpeedBonus = clampAttackSpeed(installedCount,
              speedConfig == null ? defaultAttackSpeed(installedCount) : speedConfig.get());
        ModuleConfig<Boolean> bypassConfig = module.getConfig(BYPASS_HURT_INTERVAL);
        this.bypassHurtInterval = bypassConfig == null || bypassConfig.get();
    }

    /**
     * {@return the attack speed selection bound to this installed module instance}
     */
    public AttackSpeedBonus getAttackSpeedBonus() {
        return attackSpeedBonus;
    }

    /**
     * {@return whether the hurt invulnerability bypass is enabled on this installed module instance}
     */
    public boolean isBypassEnabled() {
        return bypassHurtInterval;
    }

    /**
     * Gets the attack speed this installed unit adds for the given installed count, using the selected absolute value
     * configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return added attack speed
     */
    public double getConfiguredAttackSpeed(int installedCount) {
        return attackSpeed(installedCount, attackSpeedBonus);
    }

    /**
     * Gets the energy cost of one successful primary hit for the given installed count, using the selected absolute attack
     * speed and the bypass switch configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules
     */
    public long getConfiguredEnergyCost(int installedCount) {
        return energyCost(installedCount, attackSpeedBonus, bypassHurtInterval);
    }

    /**
     * {@return whether this configured unit has any effect to pay for on the given installed count}.
     *
     * @param installedCount number of installed units
     */
    public boolean hasAnyEffect(int installedCount) {
        return bypassHurtInterval || getConfiguredAttackSpeed(installedCount) > 0.0D;
    }

    /**
     * Adds the configured attack speed to the weapon's own attack speed modifier.
     *
     * <p>Native {@code IModuleContainerItem#adjustAttributes} calls this for every enabled module of the container, after the
     * item has written its base modifiers, so replacing the Atomic Edge's own attack speed modifier with base plus bonus is
     * the live value of this unit: the item attribute is recomputed whenever it is read, and dropping back to the plain item
     * value requires no cleanup at all. Nothing is added when the selected attack speed is zero, when the unit is disabled
     * (never called) or when the weapon cannot pay for one use, which keeps the native 1.6 attack speed. A bypass-only
     * configuration (0.0 added speed) also keeps the native speed.
     *
     * @param module installed module this instance belongs to
     * @param event  attribute modifier event of the container item
     */
    @Override
    public void adjustAttributes(IModule<TemporalOverdriveUnit> module, ItemAttributeModifierEvent event) {
        ItemStack stack = event.getItemStack();
        if (!(stack.getItem() instanceof AtomicEdgeItem)) {
            return;
        }
        int count = Math.max(1, Math.min(MAX_STACK_SIZE, module.getInstalledCount()));
        double bonus = getConfiguredAttackSpeed(count);
        long cost = getConfiguredEnergyCost(count);
        if (bonus <= 0.0D || cost <= 0L) {
            return;
        }
        //The energy of this weapon has to cover one use on top of the attack amplification reservation. Only this unit's own
        //not-yet-charged reservation is ignored here, because it is the price of the very hit this speed is meant for.
        if (AdvancedEnergy.availableBeforeReservation(stack) < cost) {
            return;
        }
        event.replaceModifier(Attributes.ATTACK_SPEED, new AttributeModifier(Item.BASE_ATTACK_SPEED_ID,
              AtomicEdgeItem.ATTACK_SPEED - 4.0D + bonus, Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
    }

    /**
     * Gets the added attack speed for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return added attack speed, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static double attackSpeed(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0.0D;
        }
        return ATTACK_SPEED_CAP_TENTHS[installedCount - 1] / 10.0D;
    }

    /**
     * Gets the energy cost of one successful primary hit for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static long energyCost(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0L;
        }
        return ENERGY_COST[installedCount - 1];
    }

    /**
     * Gets the added attack speed for the given installed unit count and absolute selection.
     *
     * @param installedCount number of installed units
     * @param selected       selected absolute added attack speed
     *
     * @return added attack speed, or {@code 0} if the count is invalid or the selection is zero
     */
    public static double attackSpeed(int installedCount, AttackSpeedBonus selected) {
        return clampedAttackSpeedTenths(installedCount, selected) / 10.0D;
    }

    /**
     * Gets the energy cost of one successful primary hit for the given installed unit count, absolute attack speed selection
     * and bypass switch.
     *
     * <p>The price of the larger share wins: {@code ceil(base * max(speed / maxSpeed, bypass ? 1 : 0))}, where {@code base}
     * is the old full-power tier cost. With the default selection at the count maximum and the bypass on, this is exactly
     * the old tier energy. A selection of zero with the bypass off has no effect and costs nothing.
     *
     * @param installedCount number of installed units
     * @param selected       selected absolute added attack speed
     * @param bypass         whether the hurt invulnerability bypass is enabled
     *
     * @return energy cost in Joules, or {@code 0} if the count is invalid or nothing is enabled
     */
    public static long energyCost(int installedCount, AttackSpeedBonus selected, boolean bypass) {
        int maximumTenths = maximumAttackSpeedTenths(installedCount);
        if (maximumTenths <= 0) {
            return 0L;
        }
        int chosenTenths = clampedAttackSpeedTenths(installedCount, selected);
        long share = Math.max(chosenTenths, bypass ? maximumTenths : 0L);
        if (share <= 0L) {
            return 0L;
        }
        long numerator = energyCost(installedCount) * share;
        long denominator = maximumTenths;
        return (numerator + denominator - 1L) / denominator;
    }

    /**
     * {@return the maximum selectable added attack speed of an installed count, in tenths}.
     *
     * @param installedCount number of installed units
     */
    public static int maximumAttackSpeedTenths(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return ATTACK_SPEED_CAP_TENTHS[installedCount - 1];
    }

    /**
     * {@return the default attack speed selection of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static AttackSpeedBonus defaultAttackSpeed(int installedCount) {
        int maximum = maximumAttackSpeedTenths(installedCount);
        return maximum <= 0 ? AttackSpeedBonus.ATTACK_SPEED_0_0 : AttackSpeedBonus.byTenths(maximum);
    }

    /**
     * {@return the number of selectable attack speed values of an installed count, derived by scanning the numeric cap}.
     *
     * @param installedCount number of installed units
     */
    public static int selectableAttackSpeedCount(int installedCount) {
        int maximum = maximumAttackSpeedTenths(installedCount);
        if (maximum <= 0) {
            return 1;
        }
        int count = 0;
        for (AttackSpeedBonus value : AttackSpeedBonus.VALUES) {
            if (value.getTenths() <= maximum) {
                count++;
            }
        }
        return count;
    }

    /**
     * Clamps an attack speed selection to the cap of the given installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected attack speed
     *
     * @return clamped selection, or {@link AttackSpeedBonus#ATTACK_SPEED_0_0} for an invalid count or a missing selection
     */
    public static AttackSpeedBonus clampAttackSpeed(int installedCount, AttackSpeedBonus selected) {
        int maximum = maximumAttackSpeedTenths(installedCount);
        if (maximum <= 0 || selected == null) {
            return AttackSpeedBonus.ATTACK_SPEED_0_0;
        }
        return AttackSpeedBonus.byTenths(Math.min(selected.getTenths(), maximum));
    }

    /**
     * {@return the selected attack speed in tenths clamped for the given installed count, or {@code 0} for an invalid count}.
     *
     * @param installedCount number of installed units
     * @param selected       selected attack speed
     */
    public static int clampedAttackSpeedTenths(int installedCount, AttackSpeedBonus selected) {
        return clampAttackSpeed(installedCount, selected).getTenths();
    }

    /**
     * Adds the native tuning configs of this unit to the given registry builder. Main appends these after the existing
     * configs, so the native saved config order of older weapons stays intact.
     *
     * @param builder registry builder of this module
     *
     * @return the given builder
     */
    public static ModuleData.ModuleDataBuilder<TemporalOverdriveUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<TemporalOverdriveUnit> builder) {
        return builder.addInstalledCountConfig(
                    TemporalOverdriveUnit::attackSpeedConfig,
                    TemporalOverdriveUnit::attackSpeedConfigCodec,
                    TemporalOverdriveUnit::attackSpeedConfigStreamCodec)
              .addConfig(ModuleBooleanConfig.create(BYPASS_HURT_INTERVAL, true));
    }

    /**
     * {@return the installed-count attack speed config of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<AttackSpeedBonus> attackSpeedConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(ATTACK_SPEED_BONUS, defaultAttackSpeed(count), selectableAttackSpeedCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #attackSpeedConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<AttackSpeedBonus>> attackSpeedConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(AttackSpeedBonus.CODEC, AttackSpeedBonus.class, selectableAttackSpeedCount(count));
    }

    /**
     * {@return the network codec of {@link #attackSpeedConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<AttackSpeedBonus>> attackSpeedConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(AttackSpeedBonus.STREAM_CODEC, AttackSpeedBonus.class, selectableAttackSpeedCount(count));
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Native Module Tweaker choices for the absolute added attack speed, displayed as short locale-neutral numbers. The sparse
     * values keep the five requested tiers (0, +0.8, +1.6, +2.4, +3.0); the installed count bounds the selectable prefix, so
     * one unit offers 0/+0.8, two units add +1.6 and three units add +2.4/+3.0. The old +0.4 and +1.2 choices are gone and are
     * migrated by the saved-data compatibility entry point.
     */
    public enum AttackSpeedBonus implements IHasTextComponent, StringRepresentable {
        ATTACK_SPEED_0_0(0),
        ATTACK_SPEED_0_8(8),
        ATTACK_SPEED_1_6(16),
        ATTACK_SPEED_2_4(24),
        ATTACK_SPEED_3_0(30);

        public static final AttackSpeedBonus[] VALUES = values();
        public static final Codec<AttackSpeedBonus> CODEC = StringRepresentable.fromEnum(AttackSpeedBonus::values);
        public static final IntFunction<AttackSpeedBonus> BY_ID = ByIdMap.continuous(AttackSpeedBonus::ordinal, VALUES, ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, AttackSpeedBonus> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, AttackSpeedBonus::ordinal);

        private final String serializedName;
        private final int tenths;
        private final Component label;

        AttackSpeedBonus(int tenths) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.tenths = tenths;
            this.label = Component.literal(String.format(Locale.ROOT, "%.1f", tenths / 10.0D));
        }

        /**
         * {@return the added attack speed in tenths this choice requests}
         */
        public int getTenths() {
            return tenths;
        }

        /**
         * {@return the choice with the given tenths}.
         *
         * @param tenths requested attack speed in tenths
         */
        public static AttackSpeedBonus byTenths(int tenths) {
            for (AttackSpeedBonus value : VALUES) {
                if (value.tenths == tenths) {
                    return value;
                }
            }
            return ATTACK_SPEED_0_0;
        }

        @Override
        public Component getTextComponent() {
            return label;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }
    }
}
