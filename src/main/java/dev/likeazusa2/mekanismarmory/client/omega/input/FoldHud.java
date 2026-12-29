package dev.likeazusa2.mekanismarmory.client.omega.input;

import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule.Kind;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.RifleAim;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperView;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponHud;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponHud.Icon;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.ability.VectorFoldAbility;
import mekanism.api.gear.IHUDElement;
import mekanism.common.config.MekanismConfig;
import mekanism.common.content.gear.HUDElement;
import mekanism.common.content.gear.HUDElement.HUDColor;
import mekanism.common.tags.MekanismTags;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector4f;

/** Local prediction only. A key press always sends the original, coordinate-free intent. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class FoldHud {
    private static final Vector4f CLIP = new Vector4f();
    private static long readyAt, deniedUntil;
    private static boolean free;
    private static int owner, range, lastCheck, remaining;
    private static Vec3 from, look, landing;
    private static Pose pose;
    private static boolean visible, projected, helmet;
    private static Component label;
    private static HUDColor color;
    private static IHUDElement row;
    private static String lastStatus;
    private static int lastValue;

    private FoldHud() { }

    public static void reset() {
        readyAt = deniedUntil = 0;
        hide();
    }

    private static void hide() {
        visible = projected = false;
        from = look = landing = null;
        row = null;
        lastStatus = null;
    }

    public static void onFeedback(long serverReadyAt) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        readyAt = serverReadyAt;
        deniedUntil = readyAt == 0 ? player.level().getGameTime() + 12 : 0;
        from = null;
    }

    private static boolean enabled(Minecraft mc, LocalPlayer player) {
        return player != null && mc.getCameraEntity() == player && mc.options.getCameraType().isFirstPerson()
              && WeaponHud.hudVisible(mc) && player.isAlive() && !player.isSpectator()
              && MekanismConfig.client.enableHUD.get() && !player.isScoping()
              && ArmoryOmegaModules.flag(player, Kind.VECTOR_FOLD, "fold_hud");
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            reset();
            return;
        }
        if (owner != player.getId()) {
            reset();
            owner = player.getId();
        }
        int selected = enabled(mc, player) ? VectorFoldAbility.range(player) : 0;
        if (selected <= 0 || SniperView.adsProgress(1) > 0 || RifleAim.progress(player, 1) > 0) {
            if (visible) hide();
            return;
        }
        visible = true;
        boolean hasHelmet = player.getItemBySlot(EquipmentSlot.HEAD).is(MekanismTags.Items.MEKASUIT_HUD_RENDERER);
        if (hasHelmet != helmet) {
            helmet = hasHelmet;
            lastStatus = null;
        }
        long now = player.level().getGameTime();
        remaining = (int) Math.clamp(readyAt - now, 0, VectorFoldAbility.COOLDOWN_TICKS);
        if (remaining > 0) {
            from = landing = null;
            int tenths = (remaining + 1) / 2;
            status(Icon.RECOVERY, HUDColor.WARNING, "cooldown", tenths);
            return;
        }

        // Recheck on movement at most every other tick. A stationary view still notices block changes.
        int age = player.tickCount - lastCheck;
        boolean canFly = VectorFoldAbility.freeFold(player);
        if (from == null || free != canFly || selected != range || pose != player.getPose() || age < 0 || age >= 6
              || age >= 2 && (!from.equals(player.position()) || !look.equals(player.getViewVector(1)))) {
            lastCheck = player.tickCount;
            free = canFly;
            range = selected;
            pose = player.getPose();
            from = player.position();
            look = player.getViewVector(1);
            var endpoint = VectorFoldAbility.findEndpoint(player, range);
            landing = endpoint == null ? null : endpoint.position();
        }
        if (landing == null) {
            status(Icon.DISABLED, HUDColor.WARNING, "unsafe", -1);
            return;
        }
        double distance = player.position().distanceTo(landing);
        var cell = OmegaEnergy.energy(player.getItemBySlot(EquipmentSlot.FEET));
        if (cell == null || cell.getEnergy() < VectorFoldAbility.ceilCost(distance)) {
            status(Icon.NO_ENERGY, HUDColor.DANGER, "empty", -1);
        } else if (deniedUntil > now) {
            status(Icon.DISABLED, HUDColor.WARNING, "blocked", -1);
        } else {
            status(Icon.READY, HUDColor.REGULAR, "distance", (int) Math.round(distance * 10));
        }
    }

    private static String decimal(int tenths) {
        return tenths / 10 + "." + tenths % 10;
    }

    private static void status(Icon icon, HUDColor tint, String key, int value) {
        if (key.equals(lastStatus) && value == lastValue) return;
        lastStatus = key;
        lastValue = value;
        color = tint;
        String translation = "hud.mekanismarmory.fold." + key;
        label = Component.empty().append(OmegaAbilityInput.FOLD_KEY.getTranslatedKeyMessage()).append("  ")
              .append(value < 0 ? Component.translatable(translation) : Component.translatable(translation, decimal(value)));
        row = helmet ? HUDElement.of(icon.texture(), label, color) : null;
    }

    public static IHUDElement helmetRow() {
        return row;
    }

    @SubscribeEvent
    public static void project(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        projected = false;
        if (!visible || landing == null || color != HUDColor.REGULAR) return;
        var eye = event.getCamera().getPosition();
        CLIP.set((float) (landing.x - eye.x), (float) (landing.y - eye.y), (float) (landing.z - eye.z), 1)
              .mul(event.getModelViewMatrix()).mul(event.getProjectionMatrix());
        projected = CLIP.w > 0.01F && Math.abs(CLIP.x) < CLIP.w && Math.abs(CLIP.y) < CLIP.w;
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Post event) {
        if (!visible) return;
        Minecraft mc = Minecraft.getInstance();
        if (!enabled(mc, mc.player)) return;
        GuiGraphics gui = event.getGuiGraphics();
        int midX = gui.guiWidth() / 2, midY = gui.guiHeight() / 2;
        int tint = color.getColorARGB();
        int x = midX, y = midY + 30;
        if (projected) {
            x = Math.round(midX * (1 + CLIP.x / CLIP.w));
            y = Math.round(midY * (1 - CLIP.y / CLIP.w));
            // The tip is the actual foot position. Keep the crosshair itself clear at steep angles.
            if (Math.abs(x - midX) > 11 || Math.abs(y - midY) > 15) {
                marker(gui, x, y + 1, 0x99071519);
                marker(gui, x, y, tint);
            }
            y += 7;
            if (Math.abs(x - midX) < 38 && Math.abs(y - midY) < 20) y = midY + 20;
        }
        if (helmet) return;
        int width = mc.font.width(label);
        if (width > gui.guiWidth() - 6) return;
        x = Math.clamp(x, width / 2 + 3, gui.guiWidth() - width / 2 - 3);
        y = Math.clamp(y, 4, gui.guiHeight() - 17);
        gui.drawCenteredString(mc.font, label, x, y, tint);
        if (remaining > 0) {
            int start = x - 20;
            gui.fill(start, y + 11, start + 40, y + 13, HUDColor.FADED.getColorARGB());
            gui.fill(start, y + 11, start + 40 - remaining * 40 / VectorFoldAbility.COOLDOWN_TICKS, y + 13, tint);
        }
    }

    private static void marker(GuiGraphics g, int x, int y, int tint) {
        // Split landing ring and downward chevron in the native HUD palette.
        g.fill(x - 5, y + 3, x + 6, y + 4, tint);
        for (int side = -1; side <= 1; side += 2) {
            g.fill(x + side * 5, y + 2, x + side * 9, y + 3, tint);
            g.fill(x + side * 9, y - 1, x + side * 11, y + 2, tint);
            g.fill(x + side * 5, y - 2, x + side * 9, y - 1, tint);
            for (int i = 0; i < 4; i++) {
                g.fill(x + side * i - 1, y - 2 - i, x + side * i + 2, y - 1 - i, tint);
            }
        }
    }
}
