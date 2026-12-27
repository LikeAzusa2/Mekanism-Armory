package dev.likeazusa2.mekanismarmory.client.audio;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.Arrays;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import org.jetbrains.annotations.Nullable;

/** All edits are local previews until Done. One sound at a time, including when browsing machinery. */
public final class ArmorySoundScreen extends Screen {
    private static final int WIDTH = 300;
    private static final int HEIGHT = 222;
    private static final int STEP = 23;
    private final Screen parent;
    private final int[] levels = ArmoryAudio.read();
    private final int[] choices = new int[levels.length];
    private final LevelSlider[] sliders = new LevelSlider[levels.length];
    private final Button[] buttons = new Button[levels.length];
    @Nullable private ArmorySoundGroup selected;
    @Nullable private SoundInstance current;
    private int age;
    private int top;

    public ArmorySoundScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    private static Component text(String name, Object... args) {
        return Component.translatable("gui.mekanismarmory.audio." + name, args);
    }

    @Override
    protected void init() {
        stop();
        ArmoryAudio.preview(levels);
        top = (height - HEIGHT) / 2;
        int left = (width - WIDTH) / 2;
        for (var group : ArmorySoundGroup.values()) {
            int id = group.ordinal();
            int y = top + 19 + STEP * id;
            boolean master = group == ArmorySoundGroup.MASTER;
            sliders[id] = addRenderableWidget(new LevelSlider(group, left, y, master ? WIDTH : 204));
            if (!master) {
                addRenderableWidget(new SampleButton(left + 208, y, 20, Component.literal("<"), b -> play(group, -1)))
                      .setTooltip(Tooltip.create(text("previous")));
                buttons[id] = addRenderableWidget(new SampleButton(left + 230, y, 48, text("play"), b -> play(group, 0)));
                buttons[id].setTooltip(Tooltip.create(subtitle(group)));
                addRenderableWidget(new SampleButton(left + 280, y, 20, Component.literal(">"), b -> play(group, 1)))
                      .setTooltip(Tooltip.create(text("next")));
            }
        }
        addRenderableWidget(Button.builder(text("reset"), b -> reset()).bounds(left, top + 202, 98, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds(left + 101, top + 202, 98, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> {
            ArmoryAudio.save(levels);
            onClose();
        }).bounds(left + 202, top + 202, 98, 20).build());
    }

    private void reset() {
        stop();
        selected = null;
        Arrays.fill(levels, 100);
        for (LevelSlider slider : sliders) slider.reset();
        ArmoryAudio.preview(levels);
    }

    private String path(ArmorySoundGroup group) {
        return group.events.get(choices[group.ordinal()]);
    }

    private Component subtitle(ArmorySoundGroup group) {
        return Component.translatable("subtitles.mekanismarmory." + path(group));
    }

    private void play(ArmorySoundGroup group, int direction) {
        boolean toggleOff = current != null && selected == group && direction == 0;
        stop();
        if (toggleOff) return;
        selected = group;
        int id = group.ordinal();
        choices[id] = Math.floorMod(choices[id] + direction, group.events.size());
        buttons[id].setTooltip(Tooltip.create(subtitle(group)));
        if (muted(group)) return;
        age = 0;
        current = new Sample(path(group), category(group));
        minecraft.getSoundManager().play(current);
        buttons[id].setMessage(text("stop"));
    }

    private static SoundSource category(ArmorySoundGroup group) {
        return group == ArmorySoundGroup.INDUSTRY ? SoundSource.BLOCKS : SoundSource.PLAYERS;
    }

    private boolean muted(ArmorySoundGroup group) {
        return ArmoryAudio.gain(path(group)) == 0 || minecraft.options.getSoundSourceVolume(SoundSource.MASTER) == 0
              || minecraft.options.getSoundSourceVolume(category(group)) == 0;
    }

    private void stop() {
        if (current != null) {
            minecraft.getSoundManager().stop(current);
            buttons[selected.ordinal()].setMessage(text("play"));
            current = null;
        }
    }

    @Override
    public void tick() {
        if (current != null && (++age >= 60 || age > 3 && !minecraft.getSoundManager().isActive(current))) stop();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public void removed() {
        stop();
        ArmoryAudio.cancelPreview();
        super.removed();
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        super.renderBackground(graphics, mouseX, mouseY, partial);
        graphics.fill(width / 2 - 156, top - 6, width / 2 + 156, top + HEIGHT + 6, 0xB810151A);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        super.render(graphics, mouseX, mouseY, partial);
        graphics.drawCenteredString(font, title, width / 2, top + 3, 0xFFFFFF);
        Component line = selected == null ? text("hint") : text("sample", choices[selected.ordinal()] + 1,
              selected.events.size(), subtitle(selected));
        if (selected != null && muted(selected)) line = text("muted", line);
        graphics.drawCenteredString(font, line, width / 2, top + 185, selected == null ? 0xB4C2C5 : 0x80EFCA);
    }

    private final class LevelSlider extends AbstractSliderButton {
        private final ArmorySoundGroup group;

        LevelSlider(ArmorySoundGroup group, int x, int y, int width) {
            super(x, y, width, 20, Component.empty(), levels[group.ordinal()] * .01);
            this.group = group;
            updateMessage();
        }

        void reset() {
            value = 1;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            int percent = levels[group.ordinal()];
            setMessage(text("level", text(group.key), percent == 0 ? CommonComponents.OPTION_OFF : Component.literal(percent + "%")));
        }

        @Override
        protected void applyValue() {
            stop();
            levels[group.ordinal()] = (int) Math.round(value * 100);
            ArmoryAudio.preview(levels);
        }
    }

    private static final class SampleButton extends Button {
        SampleButton(int x, int y, int width, Component text, OnPress press) {
            super(x, y, width, 20, text, press, DEFAULT_NARRATION);
        }

        @Override public void playDownSound(SoundManager manager) { }
    }

    private static final class Sample extends SimpleSoundInstance {
        private final ResourceLocation preview;

        Sample(String path, SoundSource source) {
            super(MekanismArmory.id(path), source, .56F, 1F, SoundInstance.createUnseededRandom(), false, 0,
                  Attenuation.NONE, 0, 0, 0, true);
            preview = MekanismArmory.id("preview." + path);
        }

        // Resolve the actual event through AbstractSoundInstance.location, but never let Mekanism
        // index a menu preview of tile.* as a running block at the listener's coordinates.
        @Override public ResourceLocation getLocation() { return preview; }
    }
}
