package dev.likeazusa2.mekanismarmory.client.seed;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.io.IOException;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;

/** Opaque core: writes depth, emits its own light, and uses only vanilla per-frame uniforms. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class DarkMatterSeedMaterial {
    private static ShaderInstance shader;
    private static final RenderType CORE = RenderType.create("armory_dark_matter_seed", DefaultVertexFormat.POSITION_TEX_COLOR,
          VertexFormat.Mode.QUADS, 32768, false, false, RenderType.CompositeState.builder()
          .setShaderState(new RenderStateShard.ShaderStateShard(() -> shader))
          .setTransparencyState(RenderStateShard.NO_TRANSPARENCY)
          .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
          .setCullState(RenderStateShard.NO_CULL)
          .setWriteMaskState(RenderStateShard.COLOR_DEPTH_WRITE).createCompositeState(false));

    @SubscribeEvent
    public static void register(RegisterShadersEvent event) throws IOException {
        event.registerShader(new ShaderInstance(event.getResourceProvider(), MekanismArmory.id("dark_matter_seed"),
              DefaultVertexFormat.POSITION_TEX_COLOR), loaded -> shader = loaded);
    }

    static RenderType core() { return CORE; }
    private DarkMatterSeedMaterial() { }
}
