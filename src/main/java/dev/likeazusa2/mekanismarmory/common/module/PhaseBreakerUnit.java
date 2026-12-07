package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
import java.util.Locale;
import java.util.function.IntFunction;
import mekanism.api.annotations.ParametersAreNotNullByDefault;
import mekanism.api.gear.ICustomModule;
import mekanism.api.gear.IModule;
import mekanism.api.gear.ModuleData;
import mekanism.api.gear.config.ModuleConfig;
import mekanism.api.gear.config.ModuleEnumConfig;
import mekanism.api.text.IHasTextComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.ByIdMap;
import net.minecraft.util.StringRepresentable;

/**
 * Shield Breaker Unit: shatters the shield of a blocking target on a fully charged primary melee hit made with the Atomic
 * Edge.
 *
 * <p>When the hit lands on a target that is actually blocking with a shield (a positive native shield block), the unit
 * adds extra durability damage to the shield, interrupts the target's block for a number of ticks and consumes energy. The
 * installed unit count sets the base tier while the native module tweaker configs select the absolute shield damage and the
 * absolute block interrupt; both selected values are the actual effects.
 *
 * <p>The configured selections are bound immutably when Mekanism constructs the custom instance for a concrete installed
 * module, and native {@code Module} rebuilds that instance whenever a config is replaced, so the next attack observes a
 * tweaker change without any static cache. This class intentionally holds no ticking or event behavior of its own; the
 * combat pipeline lives in {@code PhaseBreakerCombat}.
 *
 * <p>{@link #SHIELD_DAMAGE} and {@link #BLOCK_INTERRUPT} select the absolute shield durability damage and the absolute block
 * interrupt in ticks. Both use sparse choices ({@code 0, 8, 16, 32, 48, 64} damage and {@code 0, 20, 40, 60, 80} ticks) so
 * every option fits the native enum toggle, are bounded by the installed count (up to 64 damage respectively 80 ticks) and
 * default to that count's existing maximum. The retained values keep their historical serialized names. The selectable
 * subset is derived by scanning the numeric cap instead of assuming a fixed step. The two effects are independent: either
 * one alone works and is priced by the larger of the two normalized shares, {@code ceil(base *
 * max(shield / maxShield, interrupt / maxInterrupt))}, where {@code base} is the old full-power tier cost. A default weapon
 * therefore keeps exactly the old effects and energy, and both selections at zero produce no effect and no cost.
 */
@ParametersAreNotNullByDefault
public class PhaseBreakerUnit implements ICustomModule<PhaseBreakerUnit> {

    /**
     * Maximum number of units that can be installed.
     */
    public static final int MAX_STACK_SIZE = 4;

    /**
     * Native Module Tweaker config selecting the absolute extra shield durability damage. Bounded by the installed count.
     */
    public static final ResourceLocation SHIELD_DAMAGE = MekanismArmory.id("shield_damage");

    /**
     * Native Module Tweaker config selecting the absolute block interrupt in ticks. Bounded by the installed count.
     */
    public static final ResourceLocation BLOCK_INTERRUPT = MekanismArmory.id("block_interrupt");

    /**
     * Extra shield durability damage contributed by 1, 2, 3 and 4 installed units at the default full tier.
     */
    private static final int[] SHIELD_DAMAGE_CAP = {16, 32, 48, 64};

    /**
     * Natively applied block interrupt, in ticks, contributed by 1, 2, 3 and 4 installed units at the default full tier.
     */
    private static final int[] BLOCK_INTERRUPT_CAP = {20, 40, 60, 80};

    /**
     * Energy consumed per successful shield-breaking hit by 1, 2, 3 and 4 installed units at the default full tier.
     */
    private static final long[] ENERGY_COST = {200_000L, 400_000L, 800_000L, 1_600_000L};

    /**
     * Shield damage selection bound to the installed module instance, already clamped to the cap of the installed count.
     */
    private final ShieldDamage shieldDamage;

    /**
     * Block interrupt selection bound to the installed module instance, already clamped to the cap of the installed count.
     */
    private final BlockInterrupt blockInterrupt;

    /**
     * Creates the custom instance for a concrete installed module. Native Mekanism constructs this from the module's current
     * config list and constructs a fresh instance whenever that list is replaced, which keeps the bound configs in sync
     * with the native module tweaker without a shared static cache.
     *
     * @param module installed module whose current configs supply the absolute effects
     */
    public PhaseBreakerUnit(IModule<PhaseBreakerUnit> module) {
        int installedCount = module.getInstalledCount();
        ModuleConfig<ShieldDamage> shieldConfig = module.getConfig(SHIELD_DAMAGE);
        this.shieldDamage = clampShieldDamage(installedCount,
              shieldConfig == null ? defaultShieldDamage(installedCount) : shieldConfig.get());
        ModuleConfig<BlockInterrupt> interruptConfig = module.getConfig(BLOCK_INTERRUPT);
        this.blockInterrupt = clampBlockInterrupt(installedCount,
              interruptConfig == null ? defaultBlockInterrupt(installedCount) : interruptConfig.get());
    }

    /**
     * {@return the shield damage selection bound to this installed module instance}
     */
    public ShieldDamage getShieldDamage() {
        return shieldDamage;
    }

    /**
     * {@return the block interrupt selection bound to this installed module instance}
     */
    public BlockInterrupt getBlockInterrupt() {
        return blockInterrupt;
    }

    /**
     * Gets the extra shield durability damage this installed unit contributes for the given installed count, using the
     * selected absolute value configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return shield durability damage
     */
    public int getConfiguredShieldDamage(int installedCount) {
        return shieldDamage(installedCount, shieldDamage);
    }

    /**
     * Gets the block interrupt ticks this installed unit contributes for the given installed count, using the selected
     * absolute value configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return block interrupt ticks
     */
    public int getConfiguredBlockInterruptTicks(int installedCount) {
        return blockInterruptTicks(installedCount, blockInterrupt);
    }

    /**
     * Gets the energy cost of a successful shield-breaking hit for the given installed count, using both selected absolute
     * values configured on this module instance.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules
     */
    public long getConfiguredEnergyCost(int installedCount) {
        return energyCost(installedCount, shieldDamage, blockInterrupt);
    }

    /**
     * Gets the extra shield durability damage for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return shield durability damage, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static int shieldDamage(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return SHIELD_DAMAGE_CAP[installedCount - 1];
    }

    /**
     * Gets the block interrupt ticks for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return block interrupt ticks, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static int blockInterruptTicks(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return BLOCK_INTERRUPT_CAP[installedCount - 1];
    }

    /**
     * Gets the energy cost of a successful shield-breaking hit for the given installed unit count at the default full tier.
     *
     * @param installedCount number of installed units
     *
     * @return energy cost in Joules, or {@code 0} if the count is outside {@code 1..}{@link #MAX_STACK_SIZE}
     */
    public static long energyCost(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return ENERGY_COST[installedCount - 1];
    }

    /**
     * Gets the extra shield durability damage for the given installed unit count and selection.
     *
     * @param installedCount number of installed units
     * @param selected       selected absolute shield damage
     *
     * @return shield durability damage, or {@code 0} if the count is invalid or the selection is zero
     */
    public static int shieldDamage(int installedCount, ShieldDamage selected) {
        return clampedShieldDamage(installedCount, selected);
    }

    /**
     * Gets the block interrupt ticks for the given installed unit count and selection.
     *
     * @param installedCount number of installed units
     * @param selected       selected absolute block interrupt
     *
     * @return block interrupt ticks, or {@code 0} if the count is invalid or the selection is zero
     */
    public static int blockInterruptTicks(int installedCount, BlockInterrupt selected) {
        return clampedBlockInterrupt(installedCount, selected);
    }

    /**
     * Gets the energy cost of a successful shield-breaking hit for the given installed unit count and both absolute
     * selections.
     *
     * <p>The two effects are independent but share one payment: the price is
     * {@code ceil(base * max(shield / maxShield, interrupt / maxInterrupt))}, where {@code base} is the old full-power tier
     * cost. With both selections at their count maximum this is exactly the old tier energy; with both at zero nothing
     * happens and nothing is charged.
     *
     * @param installedCount number of installed units
     * @param shield         selected absolute shield damage
     * @param interrupt      selected absolute block interrupt
     *
     * @return energy cost in Joules, or {@code 0} if the count is invalid or both selections are zero
     */
    public static long energyCost(int installedCount, ShieldDamage shield, BlockInterrupt interrupt) {
        int maxShield = maximumShieldDamage(installedCount);
        int maxInterrupt = maximumBlockInterrupt(installedCount);
        if (maxShield <= 0 || maxInterrupt <= 0) {
            return 0L;
        }
        long shieldShare = (long) clampedShieldDamage(installedCount, shield) * maxInterrupt;
        long interruptShare = (long) clampedBlockInterrupt(installedCount, interrupt) * maxShield;
        long share = Math.max(shieldShare, interruptShare);
        if (share <= 0L) {
            return 0L;
        }
        long numerator = energyCost(installedCount) * share;
        long denominator = (long) maxShield * maxInterrupt;
        return (numerator + denominator - 1L) / denominator;
    }

    /**
     * {@return the maximum selectable shield damage of an installed count, which is also its default}.
     *
     * @param installedCount number of installed units
     */
    public static int maximumShieldDamage(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return SHIELD_DAMAGE_CAP[installedCount - 1];
    }

    /**
     * {@return the maximum selectable block interrupt of an installed count, which is also its default}.
     *
     * @param installedCount number of installed units
     */
    public static int maximumBlockInterrupt(int installedCount) {
        if (installedCount < 1 || installedCount > MAX_STACK_SIZE) {
            return 0;
        }
        return BLOCK_INTERRUPT_CAP[installedCount - 1];
    }

    /**
     * {@return the default shield damage selection of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ShieldDamage defaultShieldDamage(int installedCount) {
        int maximum = maximumShieldDamage(installedCount);
        return maximum <= 0 ? ShieldDamage.DAMAGE_0 : ShieldDamage.byDamage(maximum);
    }

    /**
     * {@return the default block interrupt selection of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static BlockInterrupt defaultBlockInterrupt(int installedCount) {
        int maximum = maximumBlockInterrupt(installedCount);
        return maximum <= 0 ? BlockInterrupt.TICKS_0 : BlockInterrupt.byTicks(maximum);
    }

    /**
     * {@return the number of selectable shield damage values of an installed count, derived by scanning the numeric cap}.
     *
     * @param installedCount number of installed units
     */
    public static int selectableShieldDamageCount(int installedCount) {
        int maximum = maximumShieldDamage(installedCount);
        if (maximum <= 0) {
            return 1;
        }
        int count = 0;
        for (ShieldDamage value : ShieldDamage.VALUES) {
            if (value.getDamage() <= maximum) {
                count++;
            }
        }
        return count;
    }

    /**
     * {@return the number of selectable block interrupt values of an installed count, derived by scanning the numeric cap}.
     *
     * @param installedCount number of installed units
     */
    public static int selectableBlockInterruptCount(int installedCount) {
        int maximum = maximumBlockInterrupt(installedCount);
        if (maximum <= 0) {
            return 1;
        }
        int count = 0;
        for (BlockInterrupt value : BlockInterrupt.VALUES) {
            if (value.getTicks() <= maximum) {
                count++;
            }
        }
        return count;
    }

    /**
     * Clamps a shield damage selection to the cap of the given installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected shield damage
     *
     * @return clamped selection, or {@link ShieldDamage#DAMAGE_0} for an invalid count or a missing selection
     */
    public static ShieldDamage clampShieldDamage(int installedCount, ShieldDamage selected) {
        int maximum = maximumShieldDamage(installedCount);
        if (maximum <= 0 || selected == null) {
            return ShieldDamage.DAMAGE_0;
        }
        return ShieldDamage.byDamage(Math.min(selected.getDamage(), maximum));
    }

    /**
     * Clamps a block interrupt selection to the cap of the given installed count.
     *
     * @param installedCount number of installed units
     * @param selected       selected block interrupt
     *
     * @return clamped selection, or {@link BlockInterrupt#TICKS_0} for an invalid count or a missing selection
     */
    public static BlockInterrupt clampBlockInterrupt(int installedCount, BlockInterrupt selected) {
        int maximum = maximumBlockInterrupt(installedCount);
        if (maximum <= 0 || selected == null) {
            return BlockInterrupt.TICKS_0;
        }
        return BlockInterrupt.byTicks(Math.min(selected.getTicks(), maximum));
    }

    /**
     * {@return the selected shield damage clamped for the given installed count, or {@code 0} for an invalid count}.
     *
     * @param installedCount number of installed units
     * @param selected       selected shield damage
     */
    public static int clampedShieldDamage(int installedCount, ShieldDamage selected) {
        return clampShieldDamage(installedCount, selected).getDamage();
    }

    /**
     * {@return the selected block interrupt clamped for the given installed count, or {@code 0} for an invalid count}.
     *
     * @param installedCount number of installed units
     * @param selected       selected block interrupt
     */
    public static int clampedBlockInterrupt(int installedCount, BlockInterrupt selected) {
        return clampBlockInterrupt(installedCount, selected).getTicks();
    }

    /**
     * Adds the native tuning configs of this unit to the given registry builder. Main appends these after the existing
     * configs, so the native saved config order of older weapons stays intact.
     *
     * @param builder registry builder of this module
     *
     * @return the given builder
     */
    public static ModuleData.ModuleDataBuilder<PhaseBreakerUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<PhaseBreakerUnit> builder) {
        return builder.addInstalledCountConfig(
                    PhaseBreakerUnit::shieldDamageConfig,
                    PhaseBreakerUnit::shieldDamageConfigCodec,
                    PhaseBreakerUnit::shieldDamageConfigStreamCodec)
              .addInstalledCountConfig(
                    PhaseBreakerUnit::blockInterruptConfig,
                    PhaseBreakerUnit::blockInterruptConfigCodec,
                    PhaseBreakerUnit::blockInterruptConfigStreamCodec);
    }

    /**
     * {@return the installed-count shield damage config of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<ShieldDamage> shieldDamageConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(SHIELD_DAMAGE, defaultShieldDamage(count), selectableShieldDamageCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #shieldDamageConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<ShieldDamage>> shieldDamageConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(ShieldDamage.CODEC, ShieldDamage.class, selectableShieldDamageCount(count));
    }

    /**
     * {@return the network codec of {@link #shieldDamageConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<ShieldDamage>> shieldDamageConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(ShieldDamage.STREAM_CODEC, ShieldDamage.class, selectableShieldDamageCount(count));
    }

    /**
     * {@return the installed-count block interrupt config of an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<BlockInterrupt> blockInterruptConfig(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.createBounded(BLOCK_INTERRUPT, defaultBlockInterrupt(count), selectableBlockInterruptCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #blockInterruptConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<BlockInterrupt>> blockInterruptConfigCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.codec(BlockInterrupt.CODEC, BlockInterrupt.class, selectableBlockInterruptCount(count));
    }

    /**
     * {@return the network codec of {@link #blockInterruptConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<BlockInterrupt>> blockInterruptConfigStreamCodec(int installedCount) {
        int count = clampCount(installedCount);
        return ModuleEnumConfig.streamCodec(BlockInterrupt.STREAM_CODEC, BlockInterrupt.class, selectableBlockInterruptCount(count));
    }

    private static int clampCount(int installedCount) {
        return Math.max(1, Math.min(MAX_STACK_SIZE, installedCount));
    }

    /**
     * Native Module Tweaker choices for the absolute shield durability damage. The sparse values keep every historical tier
     * maximum (16/32/48/64) selectable and their serialized names stable.
     */
    public enum ShieldDamage implements IHasTextComponent, StringRepresentable {
        DAMAGE_0(0),
        DAMAGE_8(8),
        DAMAGE_16(16),
        DAMAGE_32(32),
        DAMAGE_48(48),
        DAMAGE_64(64);

        public static final ShieldDamage[] VALUES = values();
        public static final Codec<ShieldDamage> CODEC = StringRepresentable.fromEnum(ShieldDamage::values);
        public static final IntFunction<ShieldDamage> BY_ID = ByIdMap.continuous(ShieldDamage::ordinal, VALUES, ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, ShieldDamage> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, ShieldDamage::ordinal);

        private final String serializedName;
        private final int damage;
        private final Component label;

        ShieldDamage(int damage) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.damage = damage;
            this.label = Component.literal(Integer.toString(damage));
        }

        /**
         * {@return the absolute shield durability damage this choice requests}
         */
        public int getDamage() {
            return damage;
        }

        /**
         * {@return the choice with the given damage value}.
         *
         * @param damage requested damage
         */
        public static ShieldDamage byDamage(int damage) {
            for (ShieldDamage value : VALUES) {
                if (value.damage == damage) {
                    return value;
                }
            }
            return DAMAGE_0;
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

    /**
     * Native Module Tweaker choices for the absolute block interrupt. The sparse values keep every historical tier maximum
     * (20/40/60/80 ticks) selectable and their serialized names stable.
     */
    public enum BlockInterrupt implements IHasTextComponent, StringRepresentable {
        TICKS_0(0),
        TICKS_20(20),
        TICKS_40(40),
        TICKS_60(60),
        TICKS_80(80);

        public static final BlockInterrupt[] VALUES = values();
        public static final Codec<BlockInterrupt> CODEC = StringRepresentable.fromEnum(BlockInterrupt::values);
        public static final IntFunction<BlockInterrupt> BY_ID = ByIdMap.continuous(BlockInterrupt::ordinal, VALUES, ByIdMap.OutOfBoundsStrategy.CLAMP);
        public static final StreamCodec<ByteBuf, BlockInterrupt> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, BlockInterrupt::ordinal);

        private final String serializedName;
        private final int ticks;
        private final Component label;

        BlockInterrupt(int ticks) {
            this.serializedName = name().toLowerCase(Locale.ROOT);
            this.ticks = ticks;
            this.label = Component.literal(Integer.toString(ticks));
        }

        /**
         * {@return the absolute block interrupt in ticks this choice requests}
         */
        public int getTicks() {
            return ticks;
        }

        /**
         * {@return the choice with the given tick count}.
         *
         * @param ticks requested ticks
         */
        public static BlockInterrupt byTicks(int ticks) {
            for (BlockInterrupt value : VALUES) {
                if (value.ticks == ticks) {
                    return value;
                }
            }
            return TICKS_0;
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
