package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.common.item.GunMagazineItem;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import mekanism.api.radial.mode.IRadialMode;
import mekanism.api.text.EnumColor;
import mekanism.api.text.IHasTextComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

/** Magazine shells selectable from the Meka-AR01 reload wheel. */
public enum GunMagazineVariant implements IRadialMode, IHasTextComponent {
    NORMAL("normal", GunMagazineItem.CAPACITY, EnumColor.INDIGO),
    HIGH_CAPACITY("high_capacity", GunMagazineItem.HIGH_CAPACITY, EnumColor.AQUA);

    private final String serializedName;
    private final int capacity;
    private final EnumColor color;

    GunMagazineVariant(String serializedName, int capacity, EnumColor color) {
        this.serializedName = serializedName;
        this.capacity = capacity;
        this.color = color;
    }

    public int capacity() { return capacity; }
    public Item item() {
        return this == NORMAL ? ArmoryGunItems.NORMAL_MAGAZINE.get() : ArmoryGunItems.HIGH_CAPACITY_MAGAZINE.get();
    }

    public String getTranslationKey() { return "magazine.mekanismarmory." + serializedName; }
    @Override public Component getTextComponent() { return Component.translatable(getTranslationKey()); }
    @Override public Component sliceName() { return getTextComponent(); }
    @Override public EnumColor color() { return color; }
    @Override public ResourceLocation icon() {
        return ResourceLocation.fromNamespaceAndPath("mekanismarmory", "textures/gui/radial/magazine_" + serializedName + ".png");
    }
}
