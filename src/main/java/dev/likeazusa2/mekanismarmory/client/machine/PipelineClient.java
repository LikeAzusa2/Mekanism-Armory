package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier;
import java.io.IOException;
import mekanism.client.render.transmitter.*;
import mekanism.common.tile.transmitter.TileEntityLogisticalTransporter;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import mekanism.common.util.MekanismUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.FastColor;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.event.RegisterItemDecorationsEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class PipelineClient {
    private PipelineClient() {}

    @SubscribeEvent
    public static void renderers(RegisterRenderers event) {
        bind(event, Kind.UNIVERSAL_CABLE, RenderUniversalCable::new);
        bind(event, Kind.MECHANICAL_PIPE, RenderMechanicalPipe::new);
        bind(event, Kind.PRESSURIZED_TUBE, RenderPressurizedTube::new);
        bind(event, Kind.LOGISTICAL_TRANSPORTER, RenderLogisticalTransporter::new);
        bind(event, Kind.THERMODYNAMIC_CONDUCTOR, RenderThermodynamicConductor::new);
    }

    @SuppressWarnings("unchecked")
    private static <T extends TileEntityTransmitter> void bind(RegisterRenderers event, Kind kind, BlockEntityRendererProvider<T> renderer) {
        for (PipelineTier tier : PipelineTier.values()) {
            event.registerBlockEntityRenderer((BlockEntityType<T>) kind.tile(tier).get(), renderer);
        }
    }

    @SubscribeEvent
    public static void colors(RegisterColorHandlersEvent.Block event) {
        for (PipelineTier tier : PipelineTier.values()) {
            event.register((state, level, pos, tint) -> {
                if (tint == 1 && level != null && pos != null && level.getBlockEntity(pos) instanceof TileEntityLogisticalTransporter tile) {
                    var color = tile.getTransmitter().getColor();
                    if (color != null) return color.getPackedColor();
                }
                return -1;
            }, Kind.LOGISTICAL_TRANSPORTER.block(tier));
        }
    }

    @SubscribeEvent
    public static void decorations(RegisterItemDecorationsEvent event) {
        for (PipelineTier tier : PipelineTier.values()) {
            badge(event, Kind.UNIVERSAL_CABLE, tier);
            badge(event, Kind.PRESSURIZED_TUBE, tier);
            badge(event, Kind.THERMODYNAMIC_CONDUCTOR, tier);
        }
    }

    private static void badge(RegisterItemDecorationsEvent event, Kind kind, PipelineTier tier) {
        var holder = kind.holder(tier);
        var icon = MekanismArmory.id("gui/icons/" + holder.getId().getPath() + ".png");
        event.register(holder, (graphics, font, stack, x, y) -> {
            if (stack.isEmpty()) return false;
            var textures = Minecraft.getInstance().getTextureManager();
            if (textures.getTexture(icon, null) == null) {
                textures.register(icon, new PipelineIcon(kind, tier));
            }
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 200);
            graphics.blit(icon, x, y, 0, 0, 16, 16, 16, 16);
            graphics.pose().popPose();
            return true;
        });
    }

    // Mekanism's GUI icons live outside the block atlas. Reuse the installed icon
    // and replace only its Ultimate accent on load and resource-pack reload.
    private static final class PipelineIcon extends SimpleTexture {
        private static final int ULTIMATE = FastColor.ABGR32.fromArgb32(0xFFEC8DE2);
        private final int accent;

        PipelineIcon(Kind kind, PipelineTier tier) {
            super(MekanismUtils.getResource(MekanismUtils.ResourceType.GUI_ICONS, "ultimate_" + kind.id + ".png"));
            accent = FastColor.ABGR32.fromArgb32(0xFF000000 | tier.color);
        }

        @Override
        protected TextureImage getTextureImage(ResourceManager resources) {
            TextureImage texture = super.getTextureImage(resources);
            try {
                texture.getImage().applyToAllPixels(pixel -> pixel == ULTIMATE ? accent : pixel);
                return texture;
            } catch (IOException e) {
                return new TextureImage(e);
            }
        }
    }
}
