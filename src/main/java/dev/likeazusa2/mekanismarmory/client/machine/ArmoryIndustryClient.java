package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryIndustryRegistration;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** Dedicated client-only mod-bus hooks; no shared ArmoryClientEvents edits are required. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ArmoryIndustryClient {
    private ArmoryIndustryClient() {
    }

    @SubscribeEvent
    public static void screens(RegisterMenuScreensEvent event) {
        event.register(ArmoryIndustryRegistration.PRECISION_MENU.get(), GuiArmoryIndustry::new);
        event.register(ArmoryIndustryRegistration.ASSEMBLER_MENU.get(), GuiArmoryIndustry::new);
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ArmoryIndustryRegistration.PRECISION_TILE.get(), ArmoryIndustryRenderer::new);
        event.registerBlockEntityRenderer(ArmoryIndustryRegistration.ASSEMBLER_TILE.get(), ArmoryIndustryRenderer::new);
    }

    @SubscribeEvent
    public static void models(ModelEvent.RegisterAdditional event) {
        for (String machine : new String[]{"precision_processor", "ammunition_assembler"}) {
            event.register(ArmoryIndustryRenderer.part(machine, "tool"));
            event.register(ArmoryIndustryRenderer.part(machine, "clamp"));
        }
    }
}
