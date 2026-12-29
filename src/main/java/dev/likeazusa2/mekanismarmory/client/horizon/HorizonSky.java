package dev.likeazusa2.mekanismarmory.client.horizon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterDimensionSpecialEffectsEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class HorizonSky extends DimensionSpecialEffects {
    static final ResourceLocation ID = MekanismArmory.id("beyond_the_horizon");
    private static final ResourceLocation STARS = MekanismArmory.id("textures/environment/horizon_stars.png");
    private static final ResourceLocation BLACK_HOLE = MekanismArmory.id("textures/environment/horizon_black_hole.png");
    private static final ResourceLocation RING = MekanismArmory.id("textures/environment/horizon_ring.png");
    private static final boolean LATE = ModList.get().isLoaded("iris");
    private static ShaderInstance sky, tunnel;
    private static CompletableFuture<Void> upload;
    private static boolean resident;
    private static final Matrix4f inverse = new Matrix4f();

    @EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Registration {
        @SubscribeEvent public static void effects(RegisterDimensionSpecialEffectsEvent event) {
            event.register(ID, new HorizonSky());
        }
        @SubscribeEvent public static void shaders(RegisterShadersEvent event) throws IOException {
            event.registerShader(new ShaderInstance(event.getResourceProvider(), MekanismArmory.id("horizon_sky"),
                  DefaultVertexFormat.POSITION), value -> sky = value);
            event.registerShader(new ShaderInstance(event.getResourceProvider(), MekanismArmory.id("horizon_tunnel"),
                  DefaultVertexFormat.POSITION), value -> tunnel = value);
        }
    }

    private HorizonSky() {
        super(Float.NaN, false, SkyType.NONE, false, true);
    }

    @Override public boolean isFoggyAt(int x, int z) { return false; }
    @Override public Vec3 getBrightnessDependentFogColor(Vec3 color, float brightness) {
        return new Vec3(.085, .081, .13);
    }

    @Override public boolean renderSky(ClientLevel level, int ticks, float partialTick, Matrix4f view, Camera camera,
          Matrix4f projection, boolean foggy, Runnable setupFog) {
        setupFog.run();
        if (!LATE && !foggy) draw(camera, projection, level);
        return true;
    }

    // Iris can replace the dimension's sky entirely. Composite only at clear depth after its world passes.
    @SubscribeEvent public static void late(RenderLevelStageEvent event) {
        if (!LATE || event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && ID.equals(mc.level.dimension().location()) && mc.getMainRenderTarget().useDepth
              && event.getCamera().getFluidInCamera() == net.minecraft.world.level.material.FogType.NONE) {
            draw(event.getCamera(), event.getProjectionMatrix(), mc.level);
        }
    }

    // Use the travel animation to decode the two layers off-thread. Ordinary worlds never request it.
    static void prepare() {
        var textures = Minecraft.getInstance().getTextureManager();
        upload = CompletableFuture.allOf(textures.preload(BLACK_HOLE, Util.backgroundExecutor()),
              textures.preload(RING, Util.backgroundExecutor()));
        resident = true;
    }

    static void releaseIfAway() {
        if (!resident || upload != null && !upload.isDone()) return;
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null || mc.level != null && ID.equals(mc.level.dimension().location())) return;
        mc.getTextureManager().release(BLACK_HOLE);
        mc.getTextureManager().release(RING);
        mc.getTextureManager().release(STARS);
        upload = null;
        resident = false;
    }

    private static void draw(Camera camera, Matrix4f projection, ClientLevel level) {
        if (sky == null) return;
        // Vanilla applies walking sway to the projection. The first two row lengths
        // retain the live focal scales under that rotation, without the step offset.
        float fx = net.minecraft.util.Mth.sqrt(projection.m00() * projection.m00() + projection.m10() * projection.m10()
              + projection.m20() * projection.m20());
        float fy = net.minecraft.util.Mth.sqrt(projection.m01() * projection.m01() + projection.m11() * projection.m11()
              + projection.m21() * projection.m21());
        if (fx <= 0 || fy <= 0) return;
        // Iris can also put walking rotations in the model-view matrix.
        inverse.rotation(camera.rotation()).scale(1F / fx, 1F / fy, 1F);
        sky.safeGetUniform("InverseView").set(inverse);
        float time = (level.getGameTime() % 72000 + Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false)) / 20f;
        sky.safeGetUniform("Phase").set(time);
        var mc = Minecraft.getInstance();
        boolean fast = mc.options.graphicsMode().get() == net.minecraft.client.GraphicsStatus.FAST;
        resident = true;
        sky.setSampler("OrbitalRing", mc.getTextureManager().getTexture(RING));
        sky.setSampler("BlackHole", mc.getTextureManager().getTexture(BLACK_HOLE));
        sky.setSampler("StarChart", fast ? mc.getTextureManager().getTexture(STARS) : 0);
        sky.safeGetUniform("Detail").set(fast ? 0f : LATE ? 1f : 2f);
        quad(sky, false);
    }

    static void tunnel(float age, float opacity, float aspect) {
        if (tunnel == null || opacity <= 0) return;
        tunnel.safeGetUniform("Travel").set(age, opacity, aspect);
        quad(tunnel, true);
    }

    private static void quad(ShaderInstance shader, boolean overlay) {
        var old = RenderSystem.getShader();
        RenderSystem.depthMask(false);
        if (overlay) {
            RenderSystem.disableDepthTest();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        } else {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(515);
        }
        try {
            RenderSystem.setShader(() -> shader);
            var out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            out.addVertex(-1, -1, 1);
            out.addVertex(1, -1, 1);
            out.addVertex(1, 1, 1);
            out.addVertex(-1, 1, 1);
            BufferUploader.drawWithShader(out.buildOrThrow());
        } finally {
            RenderSystem.setShader(() -> old);
            RenderSystem.depthMask(true);
            if (overlay) {
                RenderSystem.disableBlend();
                RenderSystem.enableDepthTest();
            }
        }
    }
}
