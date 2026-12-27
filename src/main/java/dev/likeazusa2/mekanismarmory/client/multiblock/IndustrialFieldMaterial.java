package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.MegastructureKind;
import java.io.IOException;
import java.util.EnumMap;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/** Independently reloadable materials. Intensity/shape are vertex data, never shared mutable uniforms. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class IndustrialFieldMaterial {
    private static final EnumMap<MegastructureKind, ShaderInstance> SHADERS = new EnumMap<>(MegastructureKind.class);
    private static final EnumMap<MegastructureKind, RenderType> TYPES = new EnumMap<>(MegastructureKind.class);
    private static RenderType singularity;
    private static final RenderType PACKETS = RenderType.create("armory_industrial_packets", DefaultVertexFormat.POSITION_COLOR,
          VertexFormat.Mode.QUADS, 4096, false, true, RenderType.CompositeState.builder()
          .setShaderState(RenderStateShard.RENDERTYPE_LIGHTNING_SHADER)
          .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
          .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST).setCullState(RenderStateShard.NO_CULL)
          .setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));

    @SubscribeEvent public static void register(RegisterShadersEvent event) throws IOException {
        LiquidGlassRenderer.register(event);
        LunarField.register(event);
        LunarStreams.register(event);
        SHADERS.clear(); TYPES.clear(); singularity = null;
        for (MegastructureKind kind : MegastructureKind.values()) {
            event.registerShader(new ShaderInstance(event.getResourceProvider(),
                  MekanismArmory.id("industrial_" + kind.name().toLowerCase(java.util.Locale.ROOT)), DefaultVertexFormat.POSITION_TEX_COLOR),
                  loaded -> SHADERS.put(kind, loaded));
        }
    }
    public static RenderType field(MegastructureKind kind) {
        return TYPES.computeIfAbsent(kind, key -> create(key, false));
    }
    public static RenderType singularity() {
        if (singularity == null) singularity = create(MegastructureKind.CONDENSER, true);
        return singularity;
    }
    public static RenderType packets() { return PACKETS; }
    static ShaderInstance coronaShader() { return SHADERS.get(MegastructureKind.CORONA); }
    private static RenderType create(MegastructureKind kind, boolean opaque) {
        return RenderType.create("armory_industrial_" + kind + (opaque ? "_core" : ""), DefaultVertexFormat.POSITION_TEX_COLOR,
              VertexFormat.Mode.QUADS, 262144, false, !opaque, RenderType.CompositeState.builder()
              .setShaderState(new RenderStateShard.ShaderStateShard(() -> SHADERS.get(kind)))
              .setTransparencyState(opaque ? RenderStateShard.NO_TRANSPARENCY : RenderStateShard.TRANSLUCENT_TRANSPARENCY)
              .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
              .setCullState(RenderStateShard.NO_CULL)
              .setWriteMaskState(opaque ? RenderStateShard.COLOR_DEPTH_WRITE : RenderStateShard.COLOR_WRITE)
              .createCompositeState(false));
    }
    private IndustrialFieldMaterial() { }
}

