package dev.likeazusa2.mekanismarmory.common.gun;

import com.mojang.serialization.Codec;
import io.netty.buffer.ByteBuf;
import java.util.Locale;
import java.util.function.IntFunction;
import mekanism.api.annotations.NothingNullByDefault;
import mekanism.api.radial.mode.IRadialMode;
import mekanism.api.text.EnumColor;
import mekanism.api.text.IHasTextComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.ByIdMap;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Firing mode of the Meka-Rifle.
 *
 * <p>The six modes are the complete, stable set of the weapon. The serialized name of each mode is its lower snake case
 * constant name ({@code laser}, {@code radiation}, {@code normal}, {@code armor_piercing}, {@code explosive}, {@code acid}),
 * which is what the native data component codec and the native network stream codec write. The {@link #CODEC} is the
 * persisted form and the {@link #STREAM_CODEC} is the network form; both round trip every mode.
 *
 * <p>Every mode is a native {@link IRadialMode}, so the native radial menu can render it directly: the slice name is the
 * translated {@code mode.mekanismarmory.<name>} text and the icon is a stable per mode resource location. The mode itself
 * never decides whether it is currently selectable; that is the job of {@link GunModules#isModeAvailable(net.minecraft.world.item.ItemStack, GunMode)}
 * and {@link GunModules#availableModes(net.minecraft.world.item.ItemStack)}.
 */
@NothingNullByDefault
public enum GunMode implements IRadialMode, IHasTextComponent, StringRepresentable {
    LASER(EnumColor.RED),
    RADIATION(EnumColor.BRIGHT_GREEN),
    NORMAL(EnumColor.INDIGO),
    ARMOR_PIERCING(EnumColor.AQUA),
    EXPLOSIVE(EnumColor.ORANGE),
    ACID(EnumColor.YELLOW);

    /**
     * Persisted codec of the firing mode, used by the native mode data component.
     */
    public static final Codec<GunMode> CODEC = StringRepresentable.fromEnum(GunMode::values);

    /**
     * Network codec of the firing mode, used by the native mode data component and the native radial menu.
     */
    public static final IntFunction<GunMode> BY_ID = ByIdMap.continuous(GunMode::ordinal, values(), ByIdMap.OutOfBoundsStrategy.WRAP);

    /**
     * Network stream codec of the firing mode.
     */
    public static final StreamCodec<ByteBuf, GunMode> STREAM_CODEC = ByteBufCodecs.idMapper(BY_ID, GunMode::ordinal);

    private final String serializedName;
    private final EnumColor color;

    GunMode(EnumColor color) {
        this.serializedName = name().toLowerCase(Locale.ROOT);
        this.color = color;
    }

    /**
     * {@return the mode with the given ordinal, wrapping out of range values back into the enum}
     *
     * @param ordinal ordinal of the mode
     */
    public static GunMode byIndex(int ordinal) {
        return BY_ID.apply(ordinal);
    }

    /**
     * {@return the built-in starting mode of the rifle, which is always available}
     */
    public static GunMode defaultMode() {
        return LASER;
    }

    public boolean isBeam() {
        return this == LASER || this == RADIATION;
    }

    /**
     * {@return the translation key of this mode's display name}
     */
    public String getTranslationKey() {
        return "mode.mekanismarmory." + serializedName;
    }

    /**
     * {@return the stable lower snake case serialized name of this mode}
     */
    @Override
    public String getSerializedName() {
        return serializedName;
    }

    /**
     * {@return the translated display name of this mode}
     */
    @Override
    public Component getTextComponent() {
        return Component.translatable(getTranslationKey());
    }

    /**
     * {@return the radial slice name of this mode}
     */
    @NotNull
    @Override
    public Component sliceName() {
        return getTextComponent();
    }

    /**
     * {@return the radial icon texture of this mode}
     *
     * <p>The native radial menu blits this location directly with {@code guiGraphics.blit(...)}, without adding any atlas
     * prefix or {@code .png} suffix of its own (compare {@code GuiRadialSelector}'s mode icon draw), so the location must be
     * the complete, exact texture path {@code mekanismarmory:textures/gui/radial/mode_<serialized>.png}.
     */
    @NotNull
    @Override
    public ResourceLocation icon() {
        return ResourceLocation.fromNamespaceAndPath("mekanismarmory", "textures/gui/radial/mode_" + serializedName + ".png");
    }

    /**
     * {@return the radial selection color of this mode}
     */
    @Nullable
    @Override
    public EnumColor color() {
        return color;
    }
}
