package dev.likeazusa2.mekanismarmory.common.sniper;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperItems;
import io.netty.buffer.ByteBuf;
import mekanism.api.radial.mode.IRadialMode;
import mekanism.api.text.EnumColor;
import mekanism.api.text.IHasTextComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Stable magazine identity. Only absence of the component implies the legacy Starpiercer type. */
public enum SniperAmmoType implements StringRepresentable, IRadialMode, IHasTextComponent {
    STARPIERCER("starpiercer", EnumColor.AQUA),
    NULLPOINT("nullpoint", EnumColor.YELLOW);

    public static final Codec<SniperAmmoType> CODEC = StringRepresentable.fromEnum(SniperAmmoType::values);
    public static final StreamCodec<ByteBuf, SniperAmmoType> STREAM_CODEC =
          ByteBufCodecs.idMapper(SniperAmmoType::byIndex, SniperAmmoType::ordinal);
    private final String serializedName;
    private final EnumColor color;

    SniperAmmoType(String serializedName, EnumColor color) {
        this.serializedName = serializedName;
        this.color = color;
    }

    public static SniperAmmoType defaultType() { return STARPIERCER; }

    public static SniperAmmoType byIndex(int id) {
        if (id < 0 || id >= values().length) throw new IllegalArgumentException("Unknown sniper ammunition id: " + id);
        return values()[id];
    }

    public static SniperAmmoType byName(String name) {
        for (SniperAmmoType type : values()) if (type.serializedName.equals(name)) return type;
        throw new IllegalArgumentException("Unknown sniper ammunition: " + name);
    }

    public Item getRoundItem() {
        return this == STARPIERCER ? ArmorySniperItems.STARPIERCER_ROUND.get() : ArmorySniperItems.NULLPOINT_ROUND.get();
    }

    public boolean matchesRound(ItemStack stack) { return !stack.isEmpty() && stack.is(getRoundItem()); }
    public String getTranslationKey() { return "ammo.mekanismarmory." + serializedName; }
    @Override public String getSerializedName() { return serializedName; }
    @Override public Component getTextComponent() { return Component.translatable(getTranslationKey()); }
    @Override public Component sliceName() { return getTextComponent(); }
    @Override public EnumColor color() { return color; }
    @Override public ResourceLocation icon() {
        return ResourceLocation.fromNamespaceAndPath("mekanismarmory", "textures/gui/radial/ammo_" + serializedName + ".png");
    }
}
