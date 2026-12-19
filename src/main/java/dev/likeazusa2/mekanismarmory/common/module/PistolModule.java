package dev.likeazusa2.mekanismarmory.common.module;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolScan;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryPistolModules;
import io.netty.buffer.ByteBuf;
import java.util.Locale;
import mekanism.api.gear.ICustomModule;
import mekanism.api.gear.IModule;
import mekanism.api.gear.IModuleHelper;
import mekanism.api.gear.ModuleData.ModuleDataBuilder;
import mekanism.api.gear.config.ModuleConfig;
import mekanism.api.gear.config.ModuleEnumConfig;
import mekanism.api.text.IHasTextComponent;
import mekanism.common.registration.impl.ModuleRegistryObject;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;

/** Native bounded settings for SP01 units. Units are shown in the translated control titles. */
public final class PistolModule implements ICustomModule<PistolModule> {
    public static final ResourceLocation TIME = MekanismArmory.id("mark_ticks_saved");
    public static final ResourceLocation ANGLE = MekanismArmory.id("scan_extra_degrees");
    public static final ResourceLocation TARGET_LIMIT = MekanismArmory.id("scan_target_limit");
    public static final ResourceLocation DAMAGE = MekanismArmory.id("marked_bonus_damage");

    public interface Choice extends StringRepresentable, IHasTextComponent {
        int value();

        @Override
        default Component getTextComponent() {
            return Component.literal(Integer.toString(value()));
        }

        @Override
        default String getSerializedName() {
            return toString().toLowerCase(Locale.ROOT);
        }
    }

    public enum Time implements Choice {
        TICKS_0, TICKS_4;
        @Override public int value() { return ordinal() * 4; }
    }

    public enum Angle implements Choice {
        DEGREES_0, DEGREES_3, DEGREES_6, DEGREES_9;
        @Override public int value() { return ordinal() * 3; }
    }

    public enum TargetLimit implements Choice {
        TARGETS_3, TARGETS_4, TARGETS_5, TARGETS_6;
        @Override public int value() { return PistolScan.BASE_SLOTS + ordinal(); }
    }

    public enum Damage implements Choice {
        DAMAGE_0, DAMAGE_2, DAMAGE_4, DAMAGE_6;
        @Override public int value() { return ordinal() * 2; }
    }

    private final int value;
    private final int limit;

    public PistolModule(IModule<PistolModule> module, ResourceLocation key) {
        ModuleConfig<Choice> config = module.getConfig(key);
        value = config.get().value();
        limit = ANGLE.equals(key) ? module.<TargetLimit>getConfig(TARGET_LIMIT).get().value() : PistolScan.BASE_SLOTS;
    }

    public static <E extends Enum<E> & Choice> ModuleDataBuilder<PistolModule> configure(
          ModuleDataBuilder<PistolModule> builder, ResourceLocation key, E maximum) {
        return addChoice(builder.maxStackSize(1), key, maximum);
    }

    public static ModuleDataBuilder<PistolModule> configureWideScan(ModuleDataBuilder<PistolModule> builder) {
        // Preserve the original angle position in the native saved list.
        return addChoice(configure(builder, ANGLE, Angle.DEGREES_9), TARGET_LIMIT, TargetLimit.TARGETS_6);
    }

    private static <E extends Enum<E> & Choice> ModuleDataBuilder<PistolModule> addChoice(
          ModuleDataBuilder<PistolModule> builder, ResourceLocation key, E maximum) {
        Class<E> type = maximum.getDeclaringClass();
        E[] values = type.getEnumConstants();
        var codec = StringRepresentable.fromEnum(type::getEnumConstants);
        StreamCodec<ByteBuf, E> stream = ByteBufCodecs.VAR_INT.map(index -> {
            if (index < 0 || index >= values.length) throw new IllegalArgumentException("Invalid " + key + " index " + index);
            return values[index];
        }, Enum::ordinal);
        // Mekanism disallows count-dependent factories on a one-unit module.
        return builder.addConfig(
              ModuleEnumConfig.createBounded(key, maximum, values.length),
              ModuleEnumConfig.codec(codec, type, values.length),
              ModuleEnumConfig.streamCodec(stream, type, values.length));
    }

    private static int selected(ItemStack stack, ModuleRegistryObject<PistolModule> type) {
        var module = IModuleHelper.INSTANCE.getIfEnabled(stack, type);
        return module == null ? 0 : module.getCustomInstance().value;
    }

    public static int ticksSaved(ItemStack stack) {
        return selected(stack, ArmoryPistolModules.RAPID_ACQUISITION);
    }

    public static int extraDegrees(ItemStack stack) {
        return selected(stack, ArmoryPistolModules.WIDE_SCAN);
    }

    public static int targetLimit(ItemStack stack) {
        var module = IModuleHelper.INSTANCE.getIfEnabled(stack, ArmoryPistolModules.WIDE_SCAN);
        return module == null ? PistolScan.BASE_SLOTS : module.getCustomInstance().limit;
    }

    public static int bonusDamage(ItemStack stack) {
        return selected(stack, ArmoryPistolModules.PULSE_AMPLIFICATION);
    }

    public static int scanSurcharge(int ticksSaved, int extraDegrees, int targetLimit) {
        int angleFee = Math.ceilDiv(1_000 * extraDegrees, 9);
        int slotFee = Math.ceilDiv(1_000 * (targetLimit - PistolScan.BASE_SLOTS), PistolScan.MAX_SLOTS - PistolScan.BASE_SLOTS);
        return Math.ceilDiv(500 * ticksSaved, 4) + Math.max(angleFee, slotFee);
    }

    public static int shotSurcharge(int damage) {
        return Math.ceilDiv(20_000 * damage, 6);
    }
}
