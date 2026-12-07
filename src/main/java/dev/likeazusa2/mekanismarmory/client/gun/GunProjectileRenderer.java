package dev.likeazusa2.mekanismarmory.client.gun;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.GunProjectile;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Gameplay entities stay invisible: accepted S2C snapshots own rifle flight visuals, including instant hits. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class GunProjectileRenderer extends EntityRenderer<GunProjectile> {
    public GunProjectileRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0;
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(dev.likeazusa2.mekanismarmory.common.registry.ArmoryGunEntities.PROJECTILE.get(),
              GunProjectileRenderer::new);
    }

    @Override
    public void render(GunProjectile entity, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        if (RifleShotEffects.ownsProjectile(entity.getId())) return;
        // No duplicate tracer, name tag or acid volume from a replicated gameplay entity.
        // An entity received before its accepted snapshot also stays invisible until that snapshot creates its visual.
    }

    @Override
    public ResourceLocation getTextureLocation(GunProjectile entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
