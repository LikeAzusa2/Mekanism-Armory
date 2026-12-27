package dev.likeazusa2.mekanismarmory.client.jei;

import dev.likeazusa2.mekanismarmory.client.machine.GuiPipeline;
import java.util.List;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.gui.handlers.IGuiProperties;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;

/** Optional JEI integration. Never reference JEI types from the pipeline screen. */
final class PipelineGhostHandler implements IGhostIngredientHandler<GuiPipeline> {
    private record Bounds(Class<? extends Screen> screenClass, int guiLeft, int guiTop, int guiXSize, int guiYSize,
                          int screenWidth, int screenHeight) implements IGuiProperties {}

    static void register(IGuiHandlerRegistration registration) {
        registration.addGuiScreenHandler(GuiPipeline.class, screen -> {
            // JEI also queries during ScreenEvent.Opening, before Screen.init assigns the dimensions.
            var window = Minecraft.getInstance().getWindow();
            int width = window.getGuiScaledWidth(), height = window.getGuiScaledHeight();
            Rect2i area = screen.bounds(width, height);
            return new Bounds(screen.getClass(), area.getX(), area.getY(), area.getWidth(), area.getHeight(), width, height);
        });
        registration.addGhostIngredientHandler(GuiPipeline.class, new PipelineGhostHandler());
    }

    @Override public <I> List<Target<I>> getTargetsTyped(GuiPipeline screen, ITypedIngredient<I> ingredient, boolean start) {
        Rect2i area = screen.sampleArea(ingredient.getIngredient());
        if (area == null) return List.of();
        return List.of(new Target<>() {
            @Override public Rect2i getArea() { return area; }
            @Override public void accept(I value) { screen.acceptSample(value); }
        });
    }

    @Override public void onComplete() {}
}
