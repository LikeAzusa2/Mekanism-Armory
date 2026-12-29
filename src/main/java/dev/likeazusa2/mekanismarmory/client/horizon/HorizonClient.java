package dev.likeazusa2.mekanismarmory.client.horizon;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.horizon.HorizonPacket;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import mekanism.common.config.MekanismConfig;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class HorizonClient {
    private enum Travel { OFF, ENTER, RETURN, LAND }
    private static Travel stage = Travel.OFF;
    private static long start;
    private static int prompt, progress, missing;
    private static boolean recall;
    private static BlockPos source;
    private static volatile float volume = 1f;

    private static SoundInstance sweep, interference;

    private HorizonClient() {}

    private static SoundInstance visor(SoundEvent event, float volume) {
        var sound = new SimpleSoundInstance(event.getLocation(), SoundSource.PLAYERS, volume, 1F,
              SoundInstance.createUnseededRandom(), false, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
        Minecraft.getInstance().getSoundManager().play(sound);
        return sound;
    }

    private static void stopScan() {
        if (sweep != null) Minecraft.getInstance().getSoundManager().stop(sweep);
        if (interference != null) Minecraft.getInstance().getSoundManager().stop(interference);
        sweep = interference = null;
    }

    static Component text(String key, Object... args) {
        return Component.translatable("gui.mekanismarmory.horizon." + key, args);
    }

    public static void receive(HorizonPacket packet) {
        switch (packet.action()) {
            case "ready", "recall" -> {
                recall = packet.action().equals("recall");
                var mc = Minecraft.getInstance();
                if (!recall && packet.extra() < 0 && (prompt == 0 || missing > 0) && mc.player != null
                      && (mc.options.hideGui || !MekanismConfig.client.enableHUD.get())) {
                    mc.player.playSound(net.minecraft.sounds.SoundEvents.BEACON_POWER_SELECT, .35f, 1.4f);
                }
                if (!recall && packet.extra() < 0) {
                    boolean fresh = prompt == 0 || missing >= 0 || !packet.pos().equals(source);
                    int next = packet.value();
                    HorizonScan.update(fresh, next);
                    if (fresh || next == 0 || next < progress) stopScan();
                    // Only server-confirmed edges start voices. A late packet cannot replay the attack.
                    if (next == 1 && sweep == null) sweep = visor(ArmorySounds.HORIZON_SCAN.get(), .56F);
                    if (next == 9 && interference == null && !mc.options.hideGui && MekanismConfig.client.enableHUD.get()) {
                        interference = visor(ArmorySounds.HORIZON_INTERFERENCE.get(), .38F);
                    }
                } else stopScan();
                // While holding, the server reports every tick. Drop a stale partial sweep
                // quickly if the player releases sneak or turns away between offers.
                prompt = !recall && packet.value() > 0 && packet.value() < 30 ? 4 : 16;
                if (!recall) source = packet.pos();
                progress = packet.value();
                missing = packet.extra();
            }
            case "enter" -> transition(Travel.ENTER);
            case "return" -> transition(Travel.RETURN);
            case "land" -> transition(Travel.LAND);
            case "cancel" -> transition(Travel.OFF);
            case "terminal" -> Minecraft.getInstance().setScreen(new TerminalScreen(packet.pos(), packet.value() > 0));
        }
    }

    private static void transition(Travel next) {
        stage = next;
        if (next == Travel.ENTER) {
            // Chunk preparation can delay entry past tick 30. Sync the lock to the actual pull.
            stopScan();
            visor(ArmorySounds.HORIZON_LOCK.get(), .56F);
            HorizonSky.prepare();
        } else stopScan();
        if (next != Travel.ENTER) source = null;
        start = Util.getMillis();
        prompt = 0;
        if (next == Travel.OFF) setMix(1);
    }

    public static float approach(Vec3 center) {
        if (stage != Travel.ENTER || source == null || !source.above(8).closerToCenterThan(center, .25)) return 0;
        return Mth.clamp(elapsed() / 3f, 0f, 1f);
    }

    public static float gain(ResourceLocation id) {
        return volume == 1 || (MekanismArmory.MOD_ID.equals(id.getNamespace()) && id.getPath().startsWith("horizon.")) ? 1 : volume;
    }

    private static void setMix(float value) {
        if (volume == value) return;
        volume = value;
        // Refresh active voices through SoundEngine's normal per-sound calculation. Never edit Options.
        var mc = Minecraft.getInstance();
        mc.getSoundManager().updateSourceVolume(SoundSource.AMBIENT, mc.options.getSoundSourceVolume(SoundSource.AMBIENT));
    }

    private static float elapsed() { return (Util.getMillis() - start) * .001f; }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        HorizonAmbience.clear();
        transition(Travel.OFF);
    }

    @SubscribeEvent public static void tick(ClientTickEvent.Post event) {
        HorizonAmbience.update(Minecraft.getInstance(), stage == Travel.RETURN);
        if (stage != Travel.ENTER) HorizonSky.releaseIfAway();
        if (prompt > 0 && --prompt == 0) stopScan();
        if (stage == Travel.OFF) return;
        float t = elapsed();
        if (t > 18 || (stage == Travel.LAND && t >= 1.15f)) transition(Travel.OFF);
        else setMix(switch (stage) {
            case ENTER -> 1 - Mth.clamp((t - 1.15f) * .59f, 0, .89f);
            case RETURN -> 1 - Mth.clamp(t * .65f, 0, .89f);
            case LAND -> Mth.clamp(.11f + t, .11f, 1);
            default -> 1;
        });
    }

    @SubscribeEvent public static void fov(ViewportEvent.ComputeFov event) {
        if (stage != Travel.ENTER && stage != Travel.RETURN) return;
        double amount = Mth.clamp(elapsed() / (stage == Travel.ENTER ? 3 : 1.65), 0, 1);
        double scale = Minecraft.getInstance().options.fovEffectScale().get();
        event.setFOV(event.getFOV() * (1 + scale * .30 * amount * amount));
    }

    @SubscribeEvent public static void project(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        boolean ready = stage == Travel.OFF && prompt > 0 && !recall && missing < 0;
        if (ready || stage == Travel.ENTER && elapsed() < .38F) HorizonScan.project(event, source);
    }

    @SubscribeEvent public static void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        var g = event.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        if (stage != Travel.OFF) {
            float t = elapsed();
            float shade;
            if (stage == Travel.LAND) {
                shade = 1 - t * 1.7f;
                int line = (int) (t * h);
                if (line < h) {
                    g.fillGradient(0, line - 18, w, line, 0, 0x3040EDDE);
                    g.fill(0, line, w, line + 1, 0x8740EDDE);
                }
            } else {
                float f = stage == Travel.RETURN ? t * 2 : t;
                g.flush();
                float opacity = Mth.clamp((f - 2.35f) * 1.65f, 0, 1);
                if (stage == Travel.ENTER && source != null) {
                    // Chunk warmup and the local clock need not agree. Cover the camera before crossing the
                    // 2.67-block horizon, where the field shader discards its inward-facing shell.
                    Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
                    double distance = eye.distanceTo(source.above(8).getCenter());
                    opacity = Math.max(opacity, Mth.clamp((float) (4.25 - distance) * .8f, 0, 1));
                }
                HorizonSky.tunnel(stage == Travel.RETURN ? -t : t, opacity, (float) w / h);
                if (stage == Travel.ENTER && t < .38F && !mc.options.hideGui && mc.screen == null
                      && MekanismConfig.client.enableHUD.get()) HorizonScan.draw(g, t);
                shade = Mth.clamp((f - 3.6f) * 2.5f, 0, 1) * (1 - .55f * Mth.clamp(f - 5, 0, 1));
            }
            if (shade > 0) g.fill(0, 0, w, h, (int) (255 * shade) << 24);
            return;
        }
        if (prompt <= 0 || mc.options.hideGui || mc.screen != null || !MekanismConfig.client.enableHUD.get()) return;
        if (!recall && missing < 0 && HorizonScan.draw(g, -1)) return;
        int x = w / 2, y = h / 2;
        int tint = !recall && missing > 0 ? 0xFFFFC35E : 0xFF69EDD9;
        var label = recall ? text("recall") : missing > 0 ? text("missing", missing) :
              text("stable", mc.options.keyShift.getTranslatedKeyMessage());
        g.drawCenteredString(mc.font, label, x, y + 26, tint);
        if (progress <= 0) return;
        int count = progress * 48 / (recall ? 60 : 30);
        for (int i = 0; i < 48; i++) {
            double a = i * Math.PI / 24;
            int dx = x + (int) Math.round(15 * Math.sin(a)), dy = y - (int) Math.round(15 * Math.cos(a));
            g.fill(dx-1, dy-1, dx+1, dy+1, i < count ? tint : 0x70487881);
        }
    }
}
