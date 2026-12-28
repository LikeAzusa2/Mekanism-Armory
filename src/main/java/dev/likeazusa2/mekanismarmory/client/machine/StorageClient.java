package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import dev.likeazusa2.mekanismarmory.common.storage.ArmoryStorage;
import mekanism.client.render.RenderPropertiesProvider.MekRenderProperties;
import mekanism.client.render.item.block.RenderEnergyCubeItem;
import mekanism.client.render.tileentity.RenderBin;
import mekanism.client.render.tileentity.RenderEnergyCube;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class StorageClient {
    private StorageClient() {}

    public interface CoreTint {
        void armory$setTint(int rgb);
    }

    // One model per renderer. The deferred translucent pass must retain its own color.
    private static final class CubeRenderer extends RenderEnergyCube {
        CubeRenderer(BlockEntityRendererProvider.Context context, Rank rank) {
            super(context);
            ((CoreTint) model).armory$setTint(rank.color);
        }
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        for (Rank rank : Rank.values()) {
            var storage = ArmoryStorage.get(rank);
            event.registerBlockEntityRenderer(storage.binTile.get(), RenderBin::new);
            event.registerBlockEntityRenderer(storage.cubeTile.get(), context -> new CubeRenderer(context, rank));
        }
    }

    @SubscribeEvent
    public static void items(RegisterClientExtensionsEvent event) {
        var renderer = new MekRenderProperties(RenderEnergyCubeItem.RENDERER);
        for (Rank rank : Rank.values()) event.registerItem(renderer, ArmoryStorage.get(rank).cube.asItem());
    }
}
