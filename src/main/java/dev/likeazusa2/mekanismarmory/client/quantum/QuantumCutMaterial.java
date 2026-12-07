package dev.likeazusa2.mekanismarmory.client.quantum;

import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import org.slf4j.Logger;

import java.io.IOException;

/**
 * Client-only material for the procedurally shaded quantum cut caps.
 *
 * <p>The cap triangles already carry stable planar UVs in blocks and are fully opaque, so this material only
 * replaces the plain opaque fallback. Captured equipment and skin faces keep their own render layers.</p>
 *
 * <p>Shader lifetime is owned by the engine: the instance is (re)assigned through
 * {@link RegisterShadersEvent}'s load callback on every resource reload, and the render state shard always asks
 * {@link #currentShader()} for the live reference, so a reload never leaves a stale shader bound.</p>
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class QuantumCutMaterial {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation SHADER_ID =
            ResourceLocation.fromNamespaceAndPath(MekanismArmory.MOD_ID, "quantum_cut");
    private static final int CAP_BUFFER_SIZE = 4096;

    private static volatile ShaderInstance shader;
    private static RenderType capType;

    private QuantumCutMaterial() {
    }

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) {
        // Resource reload: drop snapshots and the owned cap buffer while the old shaders are still alive,
        // because RegisterShadersEvent fires before the old shader instances are shut down.
        QuantumFragments.clearWorld();
        // Any previously loaded instance is dropped until the successor reports success.
        shader = null;
        capType = null;
        try {
            event.registerShader(new ShaderInstance(
                    event.getResourceProvider(),
                    SHADER_ID,
                    DefaultVertexFormat.POSITION_TEX
            ), loaded -> {
                shader = loaded;
                capType = null;
            });
        } catch (IOException exception) {
            LOGGER.warn("Unable to load the quantum cut shader; using the opaque violet cap fallback", exception);
        }
    }

    /** {@return the dedicated cap type, or {@code null} until the shader has compiled} */
    static RenderType capType() {
        ShaderInstance current = shader;
        if (current == null) return null;
        if (capType == null) {
            capType = RenderType.create(
                    MekanismArmory.MOD_ID + ":quantum_cut",
                    DefaultVertexFormat.POSITION_TEX,
                    VertexFormat.Mode.TRIANGLES,
                    CAP_BUFFER_SIZE,
                    false,
                    false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(QuantumCutMaterial::currentShader))
                            .setTextureState(RenderStateShard.NO_TEXTURE)
                            .setTransparencyState(RenderStateShard.NO_TRANSPARENCY)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setCullState(RenderStateShard.CULL)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .setOverlayState(RenderStateShard.NO_OVERLAY)
                            .setWriteMaskState(RenderStateShard.COLOR_DEPTH_WRITE)
                            .createCompositeState(false)
            );
        }
        return capType;
    }

    static void setTime(float seconds) {
        ShaderInstance current = shader;
        if (current == null) return;
        Uniform time = current.getUniform("u_Time");
        if (time != null) time.set(seconds);
    }

    private static ShaderInstance currentShader() {
        return shader;
    }
}
