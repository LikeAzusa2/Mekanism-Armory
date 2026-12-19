package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.gun.GunPartModels.Part;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunItems;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;

/**
 * MOD-bus registration of the Meka-Rifle client model pipeline.
 *
 * <ul>
 *   <li>registers the seven independent part models as additional standalone models;</li>
 *   <li>caches the freshly baked part models once per bake ({@link ModelEvent.BakingCompleted}), which is the only point at
 *       which a complete new model set exists; nothing clears the cache afterwards;</li>
 *   <li>wraps the main rifle item model so only it reports {@code isCustomRenderer}, delegating every other property
 *       (transforms, particle icon, overrides) to the original model;</li>
 *   <li>registers the {@link MekaRifleClientExtensions} for the rifle item.</li>
 * </ul>
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class GunModelRegistry {

    private GunModelRegistry() {
    }

    @SubscribeEvent
    public static void registerAdditional(ModelEvent.RegisterAdditional event) {
        for (Part part : Part.values()) {
            event.register(part.modelLocation());
        }
        event.register(GunPartModels.highCapacityMagazineLocation());
    }

    @SubscribeEvent
    public static void onBakingCompleted(ModelEvent.BakingCompleted event) {
        Map<Part, BakedModel> baked = new EnumMap<>(Part.class);
        for (Part part : Part.values()) {
            BakedModel model = event.getModels().get(part.modelLocation());
            if (model != null) {
                baked.put(part, model);
            }
        }
        GunPartModels.rebuild(baked);
        GunPartModels.setHighCapacityMagazine(event.getModels().get(GunPartModels.highCapacityMagazineLocation()));
        //A recovered part must be allowed to log again if it disappears in a later resource set.
        MekaRifleBewlr.resetMissingReports();
    }

    @SubscribeEvent
    public static void modifyBakingResult(ModelEvent.ModifyBakingResult event) {
        //Force isCustomRenderer ONLY on the main rifle item model, preserving every other property by delegation.
        for (Map.Entry<ModelResourceLocation, BakedModel> entry : event.getModels().entrySet()) {
            ModelResourceLocation key = entry.getKey();
            if (key.id().equals(MekanismArmory.id("meka_rifle")) && !(entry.getValue() instanceof CustomRendererModel)) {
                entry.setValue(new CustomRendererModel(entry.getValue()));
            }
        }
    }

    @SubscribeEvent
    public static void registerClientExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(MekaRifleClientExtensions.get(), ArmoryGunItems.MEKA_RIFLE.get());
    }

    /**
     * A {@link BakedModelWrapper} that reports {@link #isCustomRenderer()} as {@code true}. Every other property is
     * delegated to the wrapped model unchanged.
     *
     * <p>{@link #applyTransform(ItemDisplayContext, PoseStack, boolean)} is overridden on purpose: the wrapper base
     * implementation returns {@code originalModel.applyTransform(...)}, i.e. the <em>unwrapped</em> model. The item
     * renderer keeps the model returned from the camera-transform hook and then asks <em>that</em> model whether it has a
     * custom renderer, so returning the original would silently disable this BEWLR and fall back to the plain item model.
     * The delegate still applies the authored display transform exactly once; only the returned model identity is kept.
     */
    private static final class CustomRendererModel extends BakedModelWrapper<BakedModel> {

        private CustomRendererModel(BakedModel original) {
            super(original);
        }

        @Override
        public boolean isCustomRenderer() {
            return true;
        }

        @Override
        public BakedModel applyTransform(ItemDisplayContext cameraTransformType, PoseStack poseStack,
                                         boolean applyLeftHandTransform) {
            originalModel.applyTransform(cameraTransformType, poseStack, applyLeftHandTransform);
            return this;
        }
    }
}
