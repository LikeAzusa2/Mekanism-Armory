package dev.likeazusa2.mekanismarmory.client.machine;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.factory.ArmoryFactories.Rank;
import dev.likeazusa2.mekanismarmory.common.tank.ArmoryTanks;
import mekanism.client.render.RenderPropertiesProvider.MekRenderProperties;
import mekanism.client.render.item.block.RenderFluidTankItem;
import mekanism.client.render.tileentity.RenderFluidTank;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class TankClient {
    private TankClient() {}

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        for (Rank rank : Rank.values()) {
            event.registerBlockEntityRenderer(ArmoryTanks.get(rank).fluidTile.get(), RenderFluidTank::new);
        }
    }

    @SubscribeEvent
    public static void items(RegisterClientExtensionsEvent event) {
        var renderer = new MekRenderProperties(RenderFluidTankItem.RENDERER);
        for (Rank rank : Rank.values()) event.registerItem(renderer, ArmoryTanks.get(rank).fluid.asItem());
    }

    @SubscribeEvent
    public static void blockColors(RegisterColorHandlersEvent.Block event) {
        for (Rank rank : Rank.values()) {
            event.register((state, world, pos, tint) -> tint == 1 ? 0xFF000000 | rank.color : -1, ArmoryTanks.get(rank).fluid.value());
        }
    }

    @SubscribeEvent
    public static void itemColors(RegisterColorHandlersEvent.Item event) {
        for (Rank rank : Rank.values()) {
            event.register((stack, tint) -> tint == 1 ? 0xFF000000 | rank.color : -1, ArmoryTanks.get(rank).fluid);
        }
    }
}
