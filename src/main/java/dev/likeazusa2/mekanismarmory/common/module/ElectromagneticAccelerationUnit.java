package dev.likeazusa2.mekanismarmory.common.module;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import io.netty.buffer.ByteBuf;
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
import net.minecraft.util.StringRepresentable;

/** Two independent absolute selections after the native enabled config; no universal multiplier. */
public class ElectromagneticAccelerationUnit implements ICustomModule<ElectromagneticAccelerationUnit> {
    public static final int MAX_STACK_SIZE = 3;
    public static final ResourceLocation SNIPER_DAMAGE = MekanismArmory.id("sniper_damage");
    public static final ResourceLocation SNIPER_ARMOR_PENETRATION = MekanismArmory.id("sniper_armor_penetration");
    private final Damage damage;
    private final ArmorPenetration penetration;

    public ElectromagneticAccelerationUnit(IModule<ElectromagneticAccelerationUnit> module) {
        int count = module.getInstalledCount();
        ModuleConfig<Damage> d = module.getConfig(SNIPER_DAMAGE);
        ModuleConfig<ArmorPenetration> p = module.getConfig(SNIPER_ARMOR_PENETRATION);
        damage = clampDamage(count, d == null ? defaultDamage(count) : d.get());
        penetration = clampPenetration(count, p == null ? defaultPenetration(count) : p.get());
    }

    public Damage getDamage() {
        return damage;
    }

    public ArmorPenetration getPenetration() {
        return penetration;
    }

    public static int maximumDamage(int count) {
        return switch (count) { case 1 -> 100; case 2 -> 120; case 3 -> 160; default -> 80; };
    }

    public static int maximumPenetration(int count) {
        return count >= 1 && count <= MAX_STACK_SIZE ? 75 + 5 * count : 75;
    }

    public static Damage defaultDamage(int count) {
        return Damage.byDamage(maximumDamage(count));
    }

    public static ArmorPenetration defaultPenetration(int count) {
        return ArmorPenetration.byPercent(maximumPenetration(count));
    }

    public static Damage clampDamage(int count, Damage selected) {
        return Damage.byDamage(Math.min(maximumDamage(count), selected.getDamage()));
    }

    public static ArmorPenetration clampPenetration(int count, ArmorPenetration selected) {
        return ArmorPenetration.byPercent(Math.min(maximumPenetration(count), selected.getPercent()));
    }

    public static int selectableDamageCount(int count) {
        return switch (count) { case 1 -> 2; case 2 -> 3; case 3 -> 5; default -> 1; };
    }

    public static int selectablePenetrationCount(int count) {
        return count >= 1 && count <= MAX_STACK_SIZE ? count + 1 : 1;
    }

    public static ModuleData.ModuleDataBuilder<ElectromagneticAccelerationUnit> addTuningConfigs(
          ModuleData.ModuleDataBuilder<ElectromagneticAccelerationUnit> builder) {
        return builder.addInstalledCountConfig(ElectromagneticAccelerationUnit::damageConfig,
                    ElectromagneticAccelerationUnit::damageConfigCodec, ElectromagneticAccelerationUnit::damageConfigStreamCodec)
              .addInstalledCountConfig(ElectromagneticAccelerationUnit::penetrationConfig,
                    ElectromagneticAccelerationUnit::penetrationConfigCodec, ElectromagneticAccelerationUnit::penetrationConfigStreamCodec);
    }

    public static ModuleEnumConfig<Damage> damageConfig(int count) {
        return ModuleEnumConfig.createBounded(SNIPER_DAMAGE, defaultDamage(count), selectableDamageCount(count));
    }

    public static Codec<ModuleEnumConfig<Damage>> damageConfigCodec(int count) {
        return ModuleEnumConfig.codec(Damage.CODEC, Damage.class, selectableDamageCount(count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<Damage>> damageConfigStreamCodec(int count) {
        StreamCodec<ByteBuf, Damage> bounded = Damage.STREAM_CODEC.map(value -> checkDamage(count, value), value -> checkDamage(count, value));
        return ModuleEnumConfig.streamCodec(bounded, Damage.class, selectableDamageCount(count));
    }

    private static Damage checkDamage(int count, Damage value) {
        if (value.getDamage() > maximumDamage(count)) {
            throw new IllegalArgumentException("Sniper damage exceeds installed count");
        }
        return value;
    }

    public static ModuleEnumConfig<ArmorPenetration> penetrationConfig(int count) {
        return ModuleEnumConfig.createBounded(SNIPER_ARMOR_PENETRATION, defaultPenetration(count), selectablePenetrationCount(count));
    }

    public static Codec<ModuleEnumConfig<ArmorPenetration>> penetrationConfigCodec(int count) {
        return ModuleEnumConfig.codec(ArmorPenetration.CODEC, ArmorPenetration.class, selectablePenetrationCount(count));
    }

    public static StreamCodec<ByteBuf, ModuleEnumConfig<ArmorPenetration>> penetrationConfigStreamCodec(int count) {
        StreamCodec<ByteBuf, ArmorPenetration> bounded = ArmorPenetration.STREAM_CODEC.map(value -> checkPenetration(count, value),
              value -> checkPenetration(count, value));
        return ModuleEnumConfig.streamCodec(bounded, ArmorPenetration.class, selectablePenetrationCount(count));
    }

    private static ArmorPenetration checkPenetration(int count, ArmorPenetration value) {
        if (value.getPercent() > maximumPenetration(count)) {
            throw new IllegalArgumentException("Sniper penetration exceeds installed count");
        }
        return value;
    }

    public enum Damage implements IHasTextComponent, StringRepresentable {
        DAMAGE_80(80), DAMAGE_100(100), DAMAGE_120(120), DAMAGE_140(140), DAMAGE_160(160);
        public static final Codec<Damage> CODEC = StringRepresentable.fromEnum(Damage::values);
        public static final StreamCodec<ByteBuf, Damage> STREAM_CODEC = ByteBufCodecs.VAR_INT.map(Damage::byId, Damage::ordinal);
        private final int damage;

        Damage(int damage) { this.damage = damage; }
        public int getDamage() { return damage; }
        public static Damage byDamage(int value) {
            for (Damage damage : values()) { if (damage.damage == value) return damage; }
            throw new IllegalArgumentException("Unknown sniper damage: " + value);
        }
        private static Damage byId(int id) {
            if (id < 0 || id >= values().length) throw new IllegalArgumentException("Unknown sniper damage ordinal: " + id);
            return values()[id];
        }
        @Override public Component getTextComponent() { return Component.literal(Integer.toString(damage)); }
        @Override public String getSerializedName() { return "damage_" + damage; }
    }

    public enum ArmorPenetration implements IHasTextComponent, StringRepresentable {
        PERCENT_75(75), PERCENT_80(80), PERCENT_85(85), PERCENT_90(90);
        public static final Codec<ArmorPenetration> CODEC = StringRepresentable.fromEnum(ArmorPenetration::values);
        public static final StreamCodec<ByteBuf, ArmorPenetration> STREAM_CODEC =
              ByteBufCodecs.VAR_INT.map(ArmorPenetration::byId, ArmorPenetration::ordinal);
        private final int percent;

        ArmorPenetration(int percent) { this.percent = percent; }
        public int getPercent() { return percent; }
        public static ArmorPenetration byPercent(int value) {
            for (ArmorPenetration penetration : values()) { if (penetration.percent == value) return penetration; }
            throw new IllegalArgumentException("Unknown sniper penetration: " + value);
        }
        private static ArmorPenetration byId(int id) {
            if (id < 0 || id >= values().length) throw new IllegalArgumentException("Unknown sniper penetration ordinal: " + id);
            return values()[id];
        }
        @Override public Component getTextComponent() { return Component.literal(percent + "%"); }
        @Override public String getSerializedName() { return "percent_" + percent; }
    }
}
