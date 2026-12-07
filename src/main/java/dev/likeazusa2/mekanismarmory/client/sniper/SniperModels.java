package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class SniperModels {
    private static final Map<String, BakedModel> MODELS = new HashMap<>();
    private SniperModels() { }

    public static ModelResourceLocation location(String part) {
        return ModelResourceLocation.standalone(MekanismArmory.id("item/meka_sniper_parts/" + part));
    }

    static BakedModel part(String name) { return MODELS.get(name); }
    public static boolean complete() { return SniperAnimation.PARTS.stream().allMatch(MODELS::containsKey); }

    @SubscribeEvent
    public static void additional(ModelEvent.RegisterAdditional event) {
        SniperAnimation.PARTS.forEach(part -> event.register(location(part)));
    }

    @SubscribeEvent
    public static void baked(ModelEvent.BakingCompleted event) {
        MODELS.clear();
        SniperAnimation.PARTS.forEach(part -> {
            BakedModel model = event.getModels().get(location(part));
            if (model != null) MODELS.put(part, model);
        });
        SniperRenderer.resetMissingReports();
    }

    @SubscribeEvent
    public static void custom(ModelEvent.ModifyBakingResult event) {
        event.getModels().replaceAll((key, model) -> key.id().equals(MekanismArmory.id("meka_sniper"))
              && !(model instanceof CustomModel) ? new CustomModel(model) : model);
    }

    @SubscribeEvent
    public static void extensions(RegisterClientExtensionsEvent event) {
        event.registerItem(SniperClientExtensions.INSTANCE, ArmorySniperItems.MEKA_SNIPER.get());
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(SniperAnimation.reloadListener());
    }

    private static final class CustomModel extends BakedModelWrapper<BakedModel> {
        CustomModel(BakedModel original) { super(original); }
        @Override public boolean isCustomRenderer() { return true; }
        @Override public BakedModel applyTransform(ItemDisplayContext context, PoseStack pose, boolean left) {
            originalModel.applyTransform(context, pose, left);
            return this;
        }
    }
}
