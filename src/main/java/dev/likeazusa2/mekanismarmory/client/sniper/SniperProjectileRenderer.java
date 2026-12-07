package dev.likeazusa2.mekanismarmory.client.sniper;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.ElectromagneticProjectile;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySniperEntities;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.joml.Matrix4f;

/** Fallback for a restored/tracked flight with no release message; normal fire uses authoritative SniperShotEffects. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class SniperProjectileRenderer extends EntityRenderer<ElectromagneticProjectile> {
    private static final RenderType TRACER = RenderType.create("mekanismarmory_sniper_tracer",
          DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 1024, false, true,
          RenderType.CompositeState.builder().setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY).setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                .setCullState(RenderStateShard.NO_CULL).setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));
    public SniperProjectileRenderer(EntityRendererProvider.Context context) { super(context); shadowRadius = 0; }
    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ArmorySniperEntities.PROJECTILE.get(), SniperProjectileRenderer::new);
    }
    @Override public void render(ElectromagneticProjectile projectile, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        if (SniperShotEffects.ownsProjectile(projectile.getUUID())) return;
        if (WeaponMuzzleEffects.renderWithHand(projectile, partial)) return;
        Vec3 direction = projectile.getDeltaMovement().normalize();
        if (direction.lengthSqr() < 1E-6) return;
        Vec3 side = direction.cross(new Vec3(0,1,0));
        if (side.lengthSqr() < 1E-6) side = direction.cross(new Vec3(1,0,0));
        side = side.normalize().scale(0.012);
        Vec3 up = direction.cross(side);
        Vec3 offset = WeaponMuzzleEffects.projectileOffset(projectile, WeaponMuzzle.Kind.SNIPER, partial);
        Vec3 tail = direction.scale(-WeaponMuzzleEffects.tailLength(projectile, partial, 1.2)).add(offset);
        Vec3 head = direction.scale(0.3).add(offset);
        VertexConsumer consumer = buffers.getBuffer(TRACER);
        ribbon(consumer, pose.last().pose(), tail, head, side);
        ribbon(consumer, pose.last().pose(), tail, head, up);
        super.render(projectile, yaw, partial, pose, buffers, light);
    }
    public static void renderFromMuzzle(ElectromagneticProjectile projectile, float partial, Matrix4f matrix, MultiBufferSource buffers) {
        Vec3 direction = projectile.getDeltaMovement().normalize();
        if (direction.lengthSqr() < 1E-6) return;
        Vec3 side = direction.cross(new Vec3(0, 1, 0));
        if (side.lengthSqr() < 1E-6) side = direction.cross(new Vec3(1, 0, 0));
        side = side.normalize().scale(.012);
        Vec3 tail = direction.scale(-WeaponMuzzleEffects.tailLength(projectile, partial, 1.2));
        Vec3 head = direction.scale(.3);
        VertexConsumer consumer = buffers.getBuffer(TRACER);
        ribbon(consumer, matrix, tail, head, side);
        ribbon(consumer, matrix, tail, head, direction.cross(side));
    }
    private static void ribbon(VertexConsumer consumer, Matrix4f matrix, Vec3 tail, Vec3 head, Vec3 across) {
        vertex(consumer,matrix,tail.subtract(across),0x105AE3D4); vertex(consumer,matrix,head.subtract(across),0xF0CDFFF9);
        vertex(consumer,matrix,head.add(across),0xF0CDFFF9); vertex(consumer,matrix,tail.add(across),0x105AE3D4);
    }
    private static void vertex(VertexConsumer consumer, Matrix4f matrix, Vec3 p, int argb) {
        consumer.addVertex(matrix,(float)p.x,(float)p.y,(float)p.z).setColor(argb);
    }
    @Override public ResourceLocation getTextureLocation(ElectromagneticProjectile projectile) { return TextureAtlas.LOCATION_BLOCKS; }
}
