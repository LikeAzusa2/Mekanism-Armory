package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.transmitter.ArmoryPipelines.Kind;
import dev.likeazusa2.mekanismarmory.common.transmitter.PipelineTier;
import net.minecraft.client.gui.GuiGraphics;
import mekanism.client.render.transmitter.*;
import mekanism.common.tile.transmitter.TileEntityLogisticalTransporter;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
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
            badge(event, Kind.UNIVERSAL_CABLE, tier, 0b0010_0100_1111_0010_0100);
            badge(event, Kind.PRESSURIZED_TUBE, tier, 0b0110_0110_0110_1001_1111);
            badge(event, Kind.THERMODYNAMIC_CONDUCTOR, tier, 0b0101_1010_0101_1010_0101);
        }
    }

    // Mekanism's decorator looks up an icon by the exact registry path in its own namespace.
    private static void badge(RegisterItemDecorationsEvent event, Kind kind, PipelineTier tier, int pixels) {
        event.register(kind.holder(tier), (graphics, font, stack, x, y) -> {
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 200);
            drawMark(graphics, x + 1, y + 1, pixels, 0xFF252932);
            drawMark(graphics, x, y, pixels, 0xFF000000 | tier.color);
            graphics.pose().popPose();
            return true;
        });
    }

    private static void drawMark(GuiGraphics graphics, int x, int y, int pixels, int color) {
        for (int i = 0; i < 20; i++) {
            if ((pixels & 0x80000 >> i) != 0) {
                int left = x + i % 4;
                int top = y + i / 4;
                graphics.fill(left, top, left + 1, top + 1, color);
            }
        }
    }
}
