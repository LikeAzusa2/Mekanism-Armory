package dev.likeazusa2.mekanismarmory.common.gun;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/** Physical rifle ammunition only; beams and sniper rounds are not valid identities. */
public enum GunAmmoType implements StringRepresentable {
    NORMAL("normal", GunMode.NORMAL),
    ARMOR_PIERCING("armor_piercing", GunMode.ARMOR_PIERCING),
    EXPLOSIVE("explosive", GunMode.EXPLOSIVE);

    public static final Codec<GunAmmoType> CODEC = StringRepresentable.fromEnum(GunAmmoType::values);
    public static final StreamCodec<ByteBuf, GunAmmoType> STREAM_CODEC =
          ByteBufCodecs.idMapper(GunAmmoType::byIndex, GunAmmoType::ordinal);
    private final String name;
    private final GunMode mode;

    GunAmmoType(String name, GunMode mode) { this.name = name; this.mode = mode; }

    private static GunAmmoType byIndex(int index) {
        if (index < 0 || index >= values().length) throw new IllegalArgumentException("Unknown rifle ammunition id: " + index);
        return values()[index];
    }

    @Nullable
    public static GunAmmoType forMode(GunMode mode) {
        for (GunAmmoType type : values()) if (type.mode == mode) return type;
        return null;
    }

    @Nullable
    public static GunAmmoType forRound(ItemStack stack) {
        for (GunAmmoType type : values()) if (ArmoryGunItems.isRoundFor(stack, type.mode)) return type;
        return null;
    }

    public GunMode mode() { return mode; }
    public ItemStack round() { return ArmoryGunItems.roundFor(mode); }
    public Component text() { return mode.getTextComponent(); }
    @Override public String getSerializedName() { return name; }
}
