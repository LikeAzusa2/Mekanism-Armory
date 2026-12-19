package dev.likeazusa2.mekanismarmory.client.pistol;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects;
import dev.likeazusa2.mekanismarmory.common.entity.StarPulse;
import dev.likeazusa2.mekanismarmory.common.weapon.WeaponMuzzle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.ParticleStatus;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class StarPulseRenderer extends EntityRenderer<StarPulse> {
    private static final int LIMIT = 24;
    private static final Map<StarPulse, PulseTrail> TRAILS = new IdentityHashMap<>();
    private static final RenderType STARS = RenderType.create("mekanismarmory_star_pulses",
          DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 16_384, false, true,
          RenderType.CompositeState.builder().setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY).setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                .setCullState(RenderStateShard.NO_CULL).setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));

    StarPulseRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = 0;
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() && event.getEntity() instanceof StarPulse p) {
            Vec3 point = p.position();
            if (p.getOwner() != null && p.getOwner().distanceToSqr(p) < 9) {
                Vec3 anchor = WeaponMuzzleEffects.worldOrigin(p.getOwner().getUUID(), WeaponMuzzle.Kind.PISTOL, point);
                if (anchor.distanceToSqr(point) < .64) point = anchor;
            }
            TRAILS.put(p, new PulseTrail(point, p.position()));
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        TRAILS.clear();
    }

    @SubscribeEvent
    public static void sample(ClientTickEvent.Post event) {
        if (TRAILS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.isPaused()) return;
        TRAILS.keySet().removeIf(p -> p.isRemoved() || p.level() != mc.level);
        if (TRAILS.isEmpty()) return;
        Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
        List<StarPulse> visible = new ArrayList<>(TRAILS.keySet());
        if (visible.size() > LIMIT) visible.sort(Comparator.comparing((StarPulse p) -> p.getOwner() != mc.player)
              .thenComparingDouble(p -> p.distanceToSqr(eye)).thenComparingInt(StarPulse::getId));
        int index = 0;
        for (StarPulse pulse : visible) {
            PulseTrail trail = TRAILS.get(pulse);
            if (!trail.reported && !pulse.flying()) {
                trail.reported = true;
                if (mc.player != null && pulse.getOwner() == mc.player) {
                    var view = PistolClient.view(mc.player);
                    if (view != null) view.finish(pulse.slot(), pulse.accepted());
                }
            }
            boolean full = pulse.distanceToSqr(eye) <= 32 * 32 && index++ < LIMIT;
            trail.update(pulse.position(), full);
        }
    }

    @Override
    public boolean shouldRender(StarPulse pulse, Frustum frustum, double x, double y, double z) {
        return pulse.distanceToSqr(x, y, z) <= 96 * 96 && frustum.isVisible(pulse.getBoundingBox().inflate(16));
    }

    @Override
    public void render(StarPulse pulse, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        Minecraft mc = Minecraft.getInstance();
        var camera = mc.gameRenderer.getMainCamera();
        PulseTrail t = TRAILS.get(pulse);
        Vec3 nativeHead = pulse.getPosition(partial);
        Vec3 head = t == null || t.segments() == 0 ? nativeHead : t.point(0, partial);
        Vec3 eye = camera.getPosition().subtract(head);
        Matrix4f matrix = pose.last().pose();
        if (head != nativeHead) {
            Vec3 delta = head.subtract(nativeHead);
            matrix = new Matrix4f(matrix).translate((float) delta.x, (float) delta.y, (float) delta.z);
        }
        boolean low = mc.options.particles().get() == ParticleStatus.MINIMAL;
        // Only nearby, budgeted trails get the mesh. Retain the small marker in the distance.
        boolean model = !low && pulse.flying() && eye.lengthSqr() < 12 * 12 && t != null && t.segments() > 0
              && drawPulse(t, head.subtract(nativeHead), pose, buffers);
        VertexConsumer vertices = buffers.getBuffer(STARS);
        float fade = pulse.flying() ? 1 : Math.max(0, 1 - (Math.max(0, pulse.fadeTicks() - 1) + partial) / StarPulse.AFTERGLOW);
        if (fade <= 0) return;
        if (t != null && t.segments() > 0) {
            Vec3 from = Vec3.ZERO;
            int steps = t.segments();
            int stride = low ? 2 : 1;
            for (int i = 0; i < steps; i += stride) {
                int j = Math.min(i + stride, steps);
                Vec3 to = t.point(j, partial).subtract(head);
                Vec3 cross = to.subtract(from).cross(eye.subtract(from));
                if (cross.lengthSqr() > 1E-12) {
                    Vec3 side = cross.normalize();
                    float a = 1 - (float) i / steps, b = 1 - (float) j / steps;
                    Vec3 u = side.scale(Math.clamp(eye.distanceTo(from) * .0034, .008, .099) * (.27 + a * .73));
                    Vec3 v = side.scale(Math.clamp(eye.distanceTo(to) * .0034, .008, .099) * (.27 + b * .73));
                    if (!low) strip(vertices, matrix, from, to, u.scale(2.2), v.scale(2.2), a, b, fade, 0x05DCFF, 88);
                    strip(vertices, matrix, from, to, u, v, a, b, fade, 0x8DFFF5, 248);
                }
                from = to;
            }
        }
        if (model) return;
        double radius = Math.clamp(eye.length() * .0062, .025, .18) * (.6 + .4 * fade);
        Vec3 across = vector(new Vector3f(1, 0, 0).rotate(camera.rotation())).scale(radius);
        Vec3 up = vector(new Vector3f(0, 1, 0).rotate(camera.rotation())).scale(radius);
        if (!low) diamond(vertices, matrix, across.scale(2.2), up.scale(2.2), tint(0x0DFFF4, 105 * fade));
        if (pulse.accepted() && pulse.fadeTicks() > 1) {
            diamond(vertices, matrix, across.scale(3.6 * fade), up.scale(.50), tint(0xAEFFFF, 230 * fade));
            diamond(vertices, matrix, across.scale(.50), up.scale(3.6 * fade), tint(0xAEFFFF, 230 * fade));
        }
        diamond(vertices, matrix, across, up, tint(0xF3FFFF, 255 * fade));
    }

    private static boolean drawPulse(PulseTrail trail, Vec3 offset, PoseStack pose, MultiBufferSource buffers) {
        // Sample the full segment even at partial tick zero, where both interpolated ends coincide.
        Vec3 along = trail.point(0, 1).subtract(trail.point(1, 1));
        if (along.lengthSqr() < 1E-8) return false;
        pose.pushPose();
        try {
            pose.translate(offset.x, offset.y, offset.z);
            pose.mulPose(new Quaternionf().rotationTo(0, 0, -1, (float) along.x, (float) along.y, (float) along.z));
            pose.scale(.49F, .49F, .49F);
            pose.translate(-.5, -.5, -.5);
            PistolModels.drawPulse(ItemStack.EMPTY, pose, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
        } finally {
            pose.popPose();
        }
        return true;
    }

    private static void strip(VertexConsumer out, Matrix4f matrix, Vec3 from, Vec3 to, Vec3 u, Vec3 v,
          float a, float b, float opacity, int rgb, int alpha) {
        int ca = tint(rgb, (.25F + .75F * a) * opacity * alpha), cb = tint(rgb, (.25F + .75F * b) * opacity * alpha);
        vertex(out, matrix, from.add(u), ca);
        vertex(out, matrix, from.subtract(u), ca);
        vertex(out, matrix, to.subtract(v), cb);
        vertex(out, matrix, to.add(v), cb);
    }

    private static void diamond(VertexConsumer out, Matrix4f matrix, Vec3 x, Vec3 y, int argb) {
        vertex(out, matrix, x, argb);
        vertex(out, matrix, y, argb);
        vertex(out, matrix, x.reverse(), argb);
        vertex(out, matrix, y.reverse(), argb);
    }

    private static int tint(int rgb, float alpha) { return Math.round(alpha) << 24 | rgb; }
    private static Vec3 vector(Vector3f xyz) { return new Vec3(xyz.x, xyz.y, xyz.z); }
    private static void vertex(VertexConsumer out, Matrix4f m, Vec3 p, int color) {
        out.addVertex(m, (float) p.x, (float) p.y, (float) p.z).setColor(color);
    }

    @Override
    public ResourceLocation getTextureLocation(StarPulse entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
