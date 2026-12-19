package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.common.gun.GunMagazineVariant;
import dev.likeazusa2.mekanismarmory.common.gun.GunState;
import dev.likeazusa2.mekanismarmory.mixin.client.ArmoryAmmoRadialAccessor;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import mekanism.api.radial.RadialData;
import mekanism.api.radial.mode.IRadialMode;
import mekanism.client.gui.GuiRadialSelector;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** Native Mekanism radial UI for selecting a rifle magazine capacity. */
public final class GunMagazineRadial extends GuiRadialSelector {
    private final Map<ResourceLocation, ItemStack> magazineIcons = new HashMap<>();

    public GunMagazineRadial() {
        super(EquipmentSlot.MAINHAND, new MagazineData(), () -> Minecraft.getInstance().player);
        for (GunMagazineVariant variant : GunMagazineVariant.values()) {
            magazineIcons.put(variant.icon(), new ItemStack(variant.item()));
        }
    }

    /** Draws the actual baked magazine item model in the native radial icon bounds. */
    public boolean renderMagazineIcon(GuiGraphics graphics, ResourceLocation icon, int x, int y, int width, int height) {
        ItemStack magazine = magazineIcons.get(icon);
        if (magazine == null) return false;
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x, y, 0);
            pose.scale(width / 16F, height / 16F, 1);
            graphics.renderItem(magazine, 0, 0);
        } finally {
            pose.popPose();
        }
        return true;
    }

    @Nullable public GunMagazineVariant selected() {
        return ((ArmoryAmmoRadialAccessor) (Object) this).armory$getSelection() instanceof GunMagazineVariant variant ? variant : null;
    }

    @Override public void removed() { /* Releasing R is the only confirmation path. */ }
    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) Minecraft.getInstance().setScreen(null);
        return true;
    }
    @Override public boolean mouseClicked(double x, double y, int button) { return true; }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) { return true; }

    private static final class MagazineData extends RadialData<GunMagazineVariant> {
        private MagazineData() { super(ResourceLocation.fromNamespaceAndPath("mekanismarmory", "rifle_magazines")); }
        @Override public List<GunMagazineVariant> getModes() { return List.of(GunMagazineVariant.values()); }
        @Override public GunMagazineVariant getDefaultMode(List<GunMagazineVariant> modes) {
            var player = Minecraft.getInstance().player;
            if (player != null) {
                int capacity = GunState.maxRounds(player.getMainHandItem());
                for (GunMagazineVariant variant : modes) if (variant.capacity() == capacity) return variant;
            }
            return GunMagazineVariant.NORMAL;
        }
        @Override public int tryGetNetworkRepresentation(IRadialMode mode) {
            return mode instanceof GunMagazineVariant variant ? variant.ordinal() : -1;
        }
        @Override public int getNetworkRepresentation(GunMagazineVariant mode) { return mode.ordinal(); }
        @Override public GunMagazineVariant fromNetworkRepresentation(int id) {
            return id < 0 || id >= GunMagazineVariant.values().length ? null : GunMagazineVariant.values()[id];
        }
    }
}
