package dev.likeazusa2.mekanismarmory.client.multiblock;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryMegastructures;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.minecraft.client.resources.model.ModelResourceLocation;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ArmoryMultiblockClient {
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        for (var family : ArmoryMegastructures.FAMILIES.values()) {
            @SuppressWarnings("unchecked")
            var type = (net.minecraft.world.level.block.entity.BlockEntityType<dev.likeazusa2.mekanismarmory.common.multiblock.ArmoryMultiblockTile>)
                  (net.minecraft.world.level.block.entity.BlockEntityType<?>) family.get(dev.likeazusa2.mekanismarmory.common.multiblock.StructurePart.CONTROLLER).tile.get();
            event.registerBlockEntityRenderer(type, RenderArmoryMultiblock::new);
        }
    }
    @SubscribeEvent public static void screens(RegisterMenuScreensEvent event) {
        ArmoryMegastructures.FAMILIES.values().forEach(family -> event.register(family.menu.get(), GuiArmoryMultiblock::new));
    }
    @SubscribeEvent public static void additional(ModelEvent.RegisterAdditional event) {
        event.register(ModelResourceLocation.standalone(MekanismArmory.id("block/megastructure_port_modes")));
        ArmoryMegastructures.PARTS.stream().filter(part -> !part.role.internal).forEach(part ->
              event.register(ModelResourceLocation.standalone(MekanismArmory.id("block/" + part.id + "_ctm"))));
    }
    @SubscribeEvent public static void bake(ModelEvent.ModifyBakingResult event) {
        var models = event.getModels();
        var ports = models.get(ModelResourceLocation.standalone(MekanismArmory.id("block/megastructure_port_modes"))).getParticleIcon();
        for (var part : ArmoryMegastructures.PARTS) {
            if (part.role.internal) continue;
            var atlas = models.get(ModelResourceLocation.standalone(MekanismArmory.id("block/" + part.id + "_ctm"))).getParticleIcon();
            var casing = models.get(ModelResourceLocation.standalone(MekanismArmory.id("block/" + part.family.kind.id + "_casing_ctm"))).getParticleIcon();
            for (var state : part.block.get().getStateDefinition().getPossibleStates()) {
                var key = net.minecraft.client.renderer.block.BlockModelShaper.stateToModelLocation(state);
                var base = models.get(key);
                if (base != null) models.put(key, new ArmoryConnectedModel(base, atlas, casing, ports, state));
            }
        }
    }
    private ArmoryMultiblockClient() { }
}
