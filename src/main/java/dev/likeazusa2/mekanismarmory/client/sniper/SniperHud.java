package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.FireControlHud;
import dev.likeazusa2.mekanismarmory.client.gun.RifleAim;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class SniperHud {
    private static final ResourceLocation SCOPE = MekanismArmory.id("textures/gui/meka_sniper_scope.png");
    private static final ResourceLocation NATIVE_HUD = ResourceLocation.fromNamespaceAndPath("mekanism", "hud");
    private static final Set<ResourceLocation> SCOPE_HIDDEN_LAYERS = Set.of(
          VanillaGuiLayers.CROSSHAIR, VanillaGuiLayers.HOTBAR, VanillaGuiLayers.SELECTED_ITEM_NAME,
          VanillaGuiLayers.PLAYER_HEALTH, VanillaGuiLayers.ARMOR_LEVEL, VanillaGuiLayers.FOOD_LEVEL,
          VanillaGuiLayers.AIR_LEVEL, VanillaGuiLayers.EXPERIENCE_BAR, VanillaGuiLayers.EXPERIENCE_LEVEL,
          VanillaGuiLayers.VEHICLE_HEALTH, VanillaGuiLayers.JUMP_METER,
          ResourceLocation.fromNamespaceAndPath("mekanism", "energy_level"));

    private SniperHud() { }

    @SubscribeEvent
    public static void aimLayers(RenderGuiLayerEvent.Pre event) {
        if (!SCOPE_HIDDEN_LAYERS.contains(event.getName())) return;
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || mc.screen != null || mc.options.hideGui
              || !mc.options.getCameraType().isFirstPerson() || !player.isAlive() || player.isSpectator()) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        // Layer cancellation is frame-local; retain the helmet HUD and restore native layers after ADS fades out.
        if (SniperView.adsProgress(partial) > 0
              || event.getName().equals(VanillaGuiLayers.CROSSHAIR) && RifleAim.progress(player, partial) > 0) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void render(RenderGuiLayerEvent.Pre event) {
        // The opaque scope margins must be drawn before the helmet's native holographic HUD.
        if (!event.getName().equals(NATIVE_HUD)) return;
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || mc.screen != null || mc.options.hideGui
              || !mc.options.getCameraType().isFirstPerson()) return;
        GuiGraphics gui = event.getGuiGraphics();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        float ads = SniperView.adsProgress(partial);
        if (ads > 0) drawScope(gui, ads);
        FireControlHud.render(gui, partial);
    }

    private static void drawScope(GuiGraphics gui, float alpha) {
        int size = Math.min(gui.guiWidth(), gui.guiHeight());
        int x = (gui.guiWidth() - size) / 2, y = (gui.guiHeight() - size) / 2;
        int black = ((int) (255 * alpha)) << 24;
        gui.fill(0, 0, x, gui.guiHeight(), black);
        gui.fill(x + size, 0, gui.guiWidth(), gui.guiHeight(), black);
        gui.fill(x, 0, x + size, y, black);
        gui.fill(x, y + size, x + size, gui.guiHeight(), black);
        gui.flush();
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(1, 1, 1, alpha);
        try {
            gui.blit(SCOPE, x, y, size, size, 0, 0, 512, 512, 512, 512);
            gui.flush();
        } finally {
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.disableBlend();
        }
    }
}
