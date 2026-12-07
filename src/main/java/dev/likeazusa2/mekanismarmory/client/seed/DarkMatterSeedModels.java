package dev.likeazusa2.mekanismarmory.client.seed;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryChemicals;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.model.BakedModelWrapper;

/** Independent, reloadable Blockbench cage. The registered item and its components stay native. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class DarkMatterSeedModels {
    private static BakedModel housing;
    private static List<BakedQuad> emission = List.of();

    public static ModelResourceLocation location(String part) {
        return ModelResourceLocation.standalone(MekanismArmory.id("item/dark_matter_seed_parts/" + part));
    }

    static BakedModel housing() { return housing; }
    static List<BakedQuad> emission() { return emission; }

    @SubscribeEvent
    public static void additional(ModelEvent.RegisterAdditional event) {
        event.register(location("housing"));
        event.register(location("emission"));
    }

    @SubscribeEvent
    public static void baked(ModelEvent.BakingCompleted event) {
        housing = event.getModels().get(location("housing"));
        BakedModel glow = event.getModels().get(location("emission"));
        emission = glow == null ? List.of() : List.copyOf(glow.getQuads(null, null, RandomSource.create(42)));
        DarkMatterSeedRenderer.resetMissingReport();
    }

    @SubscribeEvent
    public static void custom(ModelEvent.ModifyBakingResult event) {
        event.getModels().replaceAll((key, model) -> key.id().equals(MekanismArmory.id("dark_matter_seed"))
              && !(model instanceof AnimatedModel) ? new AnimatedModel(model) : model);
    }

    @SubscribeEvent
    public static void extensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new IClientItemExtensions() {
            @Override
            public net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return DarkMatterSeedRenderer.get();
            }
        }, ArmoryChemicals.DARK_MATTER_SEED.get());
    }

    private static final class AnimatedModel extends BakedModelWrapper<BakedModel> {
        AnimatedModel(BakedModel base) { super(base); }
        @Override public boolean isCustomRenderer() { return true; }
        @Override public BakedModel applyTransform(ItemDisplayContext context, PoseStack pose, boolean left) {
            originalModel.applyTransform(context, pose, left);
            return this;
        }
    }

    private DarkMatterSeedModels() { }
}
