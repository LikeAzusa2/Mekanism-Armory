package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.multiblock.distillation.Distillation;
import dev.likeazusa2.mekanismarmory.common.multiblock.electrolysis.Electrolysis;
import dev.likeazusa2.mekanismarmory.common.multiblock.rotary.PhaseRotary;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelResourceLocation;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ArmoryMultiblockClient {
    @SubscribeEvent public static void buffers(net.neoforged.neoforge.client.event.RegisterRenderBuffersEvent event) {
        // Draw the optical field after the solid inlays, so distant rails cannot show through the horizon.
        event.registerRenderBuffer(LiquidGlassRenderer.TYPE);
        event.registerRenderBuffer(LunarStreams.TYPE);
        event.registerRenderBuffer(LunarField.FIELD);
        event.registerRenderBuffer(CoronaField.SURFACE);
        event.registerRenderBuffer(CoronaField.TYPE);
    }
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(Distillation.TILE.get(), ctx -> new RenderTower());
        event.registerBlockEntityRenderer(Electrolysis.TILE.get(), ctx -> new RenderCell());
        event.registerBlockEntityRenderer(PhaseRotary.TILE.get(), ctx -> new RenderRotor());
        for (var part : ArmoryMegastructures.PARTS) {
            if (!part.role.segment()) continue;
            @SuppressWarnings("unchecked")
            var type = (net.minecraft.world.level.block.entity.BlockEntityType<dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockTile>)
                  (net.minecraft.world.level.block.entity.BlockEntityType<?>) part.tile.get();
            event.registerBlockEntityRenderer(type, context -> new LiquidGlassRenderer());
        }
        for (var part : ArmoryMegastructures.PARTS) {
            if (part.role != dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart.CONTROLLER
                  && part.role != dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart.CASING) continue;
            @SuppressWarnings("unchecked")
            var type = (net.minecraft.world.level.block.entity.BlockEntityType<dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockTile>)
                  (net.minecraft.world.level.block.entity.BlockEntityType<?>) part.tile.get();
            event.registerBlockEntityRenderer(type, RenderArmoryMultiblock::new);
        }
    }
    @SubscribeEvent public static void screens(RegisterMenuScreensEvent event) {
        event.register(Distillation.MENU.get(), GuiTower::new);
        event.register(Electrolysis.MENU.get(), GuiCell::new);
        event.register(PhaseRotary.MENU.get(), GuiRotor::new);
        ArmoryMegastructures.FAMILIES.values().forEach(family -> event.register(family.menu.get(), GuiArmoryMultiblock::new));
    }
    @SubscribeEvent public static void additional(ModelEvent.RegisterAdditional event) {
        event.register(ModelResourceLocation.standalone(MekanismArmory.id("block/megastructure_port_modes")));
        ArmoryMegastructures.PARTS.stream().filter(part -> !part.role.internal && part.role != dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart.ARRAY_EMITTER).forEach(part ->
              event.register(ModelResourceLocation.standalone(MekanismArmory.id("block/" + part.id + "_ctm"))));
    }
    @SubscribeEvent public static void bake(ModelEvent.ModifyBakingResult event) {
        var models = event.getModels();
        CoronaWindowModel.install(models);
        TrayConnectedModel.install(event);
        OutpostModel.install(event);
        CellModel.install(event);
        var lunarIcon = event.getTextureGetter().apply(new Material(TextureAtlas.LOCATION_BLOCKS,
              MekanismArmory.id("block/megastructures/lunar_array_controller_led")));
        var ports = models.get(ModelResourceLocation.standalone(MekanismArmory.id("block/megastructure_port_modes"))).getParticleIcon();
        for (var part : ArmoryMegastructures.PARTS) {
            if (part.role.internal || part.role == dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart.ARRAY_EMITTER) continue;
            var atlas = models.get(ModelResourceLocation.standalone(MekanismArmory.id("block/" + part.id + "_ctm"))).getParticleIcon();
            var casing = models.get(ModelResourceLocation.standalone(MekanismArmory.id("block/" + part.family.kind.id + "_casing_ctm"))).getParticleIcon();
            for (var state : part.block.get().getStateDefinition().getPossibleStates()) {
                var key = net.minecraft.client.renderer.block.BlockModelShaper.stateToModelLocation(state);
                var base = models.get(key);
                if (base != null) models.put(key, new ArmoryConnectedModel(base, atlas, casing, ports, lunarIcon, state));
            }
        }
    }
    private ArmoryMultiblockClient() { }
}
