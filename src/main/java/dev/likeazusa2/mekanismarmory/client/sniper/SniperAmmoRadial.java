package dev.likeazusa2.mekanismarmory.client.sniper;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperAmmoType;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperState;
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
import org.lwjgl.glfw.GLFW;
import org.jetbrains.annotations.Nullable;

/** Native Mek torus rendering; selection is an intent, never a native mode write or a close side effect. */
public final class SniperAmmoRadial extends GuiRadialSelector {
    private final Map<ResourceLocation, ItemStack> ammoIcons = new HashMap<>();

    public SniperAmmoRadial() {
        super(EquipmentSlot.MAINHAND, new AmmoData(), () -> Minecraft.getInstance().player);
        for (SniperAmmoType type : SniperAmmoType.values()) {
            ammoIcons.put(type.icon(), new ItemStack(type.getRoundItem()));
        }
    }

    /** Uses the current baked item model, textures and GUI transform inside Mek's original icon bounds. */
    public boolean renderAmmoIcon(GuiGraphics graphics, ResourceLocation icon, int x, int y, int width, int height) {
        ItemStack round = ammoIcons.get(icon);
        if (round == null) return false;
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(x, y, 0);
            pose.scale(width / 16F, height / 16F, 1);
            graphics.renderItem(round, 0, 0);
        } finally {
            pose.popPose();
        }
        return true;
    }

    @Nullable public SniperAmmoType selected() {
        return ((ArmoryAmmoRadialAccessor) (Object) this).armory$getSelection() instanceof SniperAmmoType mode ? mode : null;
    }

    @Override public void removed() { /* Explicit R release is the sole confirmation path. */ }
    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) Minecraft.getInstance().setScreen(null);
        return true;
    }
    @Override public boolean mouseClicked(double x, double y, int button) { return true; }
    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) { return true; }

    private static final class AmmoData extends RadialData<SniperAmmoType> {
        private AmmoData() { super(MekanismArmory.id("sniper_ammunition")); }
        @Override public List<SniperAmmoType> getModes() { return List.of(SniperAmmoType.values()); }
        @Override public SniperAmmoType getDefaultMode(List<SniperAmmoType> modes) {
            var player = Minecraft.getInstance().player;
            return player == null ? SniperAmmoType.STARPIERCER : SniperState.getAmmoType(player.getMainHandItem());
        }
        @Override public int tryGetNetworkRepresentation(IRadialMode mode) { return mode instanceof SniperAmmoType ammo ? ammo.ordinal() : -1; }
        @Override public int getNetworkRepresentation(SniperAmmoType mode) { return mode.ordinal(); }
        @Override public SniperAmmoType fromNetworkRepresentation(int id) { return id < 0 || id >= SniperAmmoType.values().length ? null : SniperAmmoType.values()[id]; }
    }
}
