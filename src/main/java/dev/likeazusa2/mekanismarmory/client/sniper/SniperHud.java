package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.RifleAim;
import dev.likeazusa2.mekanismarmory.common.item.MekaSniperItem;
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
    private SniperHud() { }

    @SubscribeEvent
    public static void aimLayers(RenderGuiLayerEvent.Pre event) {
        boolean crosshair = event.getName().equals(VanillaGuiLayers.CROSSHAIR);
        boolean hotbar = event.getName().equals(VanillaGuiLayers.HOTBAR)
              || event.getName().equals(VanillaGuiLayers.SELECTED_ITEM_NAME);
        if (!crosshair && !hotbar) return;
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null || mc.level == null || mc.screen != null || mc.options.hideGui
              || !mc.options.getCameraType().isFirstPerson() || !player.isAlive() || player.isSpectator()) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        // Layer cancellation is frame-local; retain the helmet HUD and restore native layers after ADS fades out.
        if (SniperView.adsProgress(partial) > 0 || crosshair && RifleAim.progress(player, partial) > 0) {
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
              || !(player.getMainHandItem().getItem() instanceof MekaSniperItem)) return;
        GuiGraphics gui = event.getGuiGraphics();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        float ads = SniperView.adsProgress(partial);
        if (mc.options.getCameraType().isFirstPerson() && ads > 0) drawScope(gui, ads);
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
