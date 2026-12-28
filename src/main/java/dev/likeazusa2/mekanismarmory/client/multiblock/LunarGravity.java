package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.audio.ArmoryAudio;
import dev.likeazusa2.mekanismarmory.client.horizon.HorizonClient;
import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Composite the array over the finished world, outside shader-pack geometry and shadow passes. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class LunarGravity {
    private record Field(Vec3 center, Vec3 local, double time, float charge, double distanceSq) {}
    private static final ArrayList<Field> pending = new ArrayList<>();
    private static final Comparator<Field> FAR_FIRST = Comparator.comparingDouble(Field::distanceSq).reversed();
    private static float fogStart, fogEnd;
    private static int color, depth, width, height;
    private static int left, bottom, right, top;

    static void submit(Vec3 center, Vec3 local, double time, float charge) {
        // Iris can visit a block entity more than once. Draw using the main camera at AFTER_LEVEL.
        fogStart = RenderSystem.getShaderFogStart();
        fogEnd = RenderSystem.getShaderFogEnd();
        for (int i = 0; i < pending.size(); i++) {
            if (pending.get(i).center.equals(center)) return;
        }
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        pending.add(new Field(center, local, time, charge, center.distanceToSqr(camera)));
    }

    @SubscribeEvent
    public static void begin(RenderFrameEvent.Pre event) {
        pending.clear();
    }

    static void release() {
        if (color != 0) TextureUtil.releaseTextureId(color);
        if (depth != 0) TextureUtil.releaseTextureId(depth);
        color = depth = width = height = 0;
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || pending.isEmpty()) return;
        var mc = Minecraft.getInstance();
        var target = mc.getMainRenderTarget();
        var camera = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        var poses = new PoseStack();
        var stack = RenderSystem.getModelViewStack();
        var oldProjection = RenderSystem.getProjectionMatrix();
        var sorting = RenderSystem.getVertexSorting();
        var oldShader = RenderSystem.getShader();
        float oldStart = RenderSystem.getShaderFogStart(), oldEnd = RenderSystem.getShaderFogEnd();
        var view = event.getModelViewMatrix();
        var projection = event.getProjectionMatrix();
        stack.pushMatrix();
        try {
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            stack.set(view);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(projection, sorting);
            left = target.width;
            bottom = target.height;
            top = right = 0;
            boolean warp = ArmoryAudio.LUNAR_LENSING.get() && target.useDepth && target.frameBufferId > 0
                  && GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == target.frameBufferId
                  && GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) == target.frameBufferId;
            if (pending.size() > 1) pending.sort(FAR_FIRST);
            for (Field f : pending) {
                Vec3 offset = f.center.subtract(camera);
                double d2 = f.distanceSq;
                poses.pushPose();
                poses.translate(offset.x, offset.y, offset.z);
                LunarStreams.draw(poses, buffers, f.local, f.charge, d2);
                LunarField.draw(poses, buffers, f.time, f.charge, HorizonClient.approach(f.center));
                poses.popPose();
                if (warp && d2 < 56 * 56 && d2 > 4 && f.charge > .22F) {
                    include(target, view, projection, offset);
                }
            }
            buffers.endBatch(LunarStreams.TYPE);
            // One shared snapshot, including the filaments, before any horizon is drawn.
            capture(target, LunarField.shader);
            buffers.endBatch(LunarField.FIELD);
        } finally {
            pending.clear();
            stack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(oldProjection, sorting);
            RenderSystem.setShader(() -> oldShader);
            RenderSystem.setShaderFogStart(oldStart);
            RenderSystem.setShaderFogEnd(oldEnd);
        }
    }

    // Include only the projected lens, with a margin for linear filtering.
    private static void include(RenderTarget target, Matrix4f view, Matrix4f projection, Vec3 offset) {
        Vector3f c = view.transformPosition(offset.toVector3f());
        float r = 6.95F;
        if (c.z >= r) return;
        if (c.z >= -r - .01F || projection.m01() != 0 || projection.m10() != 0 || projection.m23() != -1) {
            left = bottom = 0;
            right = target.width;
            top = target.height;
            return;
        }
        // For an ordinary perspective matrix, project the tangent lines of the sphere.
        // This avoids copying the large empty corners of a view-aligned 3D box.
        float inv = 1F / (c.z * c.z - r * r);
        float midX = .5F * target.width * (1 - projection.m20() - projection.m00() * c.x * c.z * inv);
        float midY = .5F * target.height * (1 - projection.m21() - projection.m11() * c.y * c.z * inv);
        float rx = .5F * target.width * r * Math.abs(projection.m00()) * inv *
              (float)Math.sqrt(c.x*c.x + c.z*c.z - r*r);
        float ry = .5F * target.height * r * Math.abs(projection.m11()) * inv *
              (float)Math.sqrt(c.y*c.y + c.z*c.z - r*r);
        if (midX + rx < 0 || midX - rx > target.width || midY + ry < 0 || midY - ry > target.height) return;
        left = Math.min(left, Math.max(0, (int)(midX - rx) - 2));
        bottom = Math.min(bottom, Math.max(0, (int)(midY - ry) - 2));
        right = Math.max(right, Math.min(target.width, (int)(midX + rx) + 3));
        top = Math.max(top, Math.min(target.height, (int)(midY + ry) + 3));
    }

    private static void capture(RenderTarget target, ShaderInstance shader) {
        if (shader == null) return;
        int w = right - left, h = top - bottom;
        if (w <= 0 || h <= 0) {
            shader.safeGetUniform("SceneRect").set(0F, 0F, 0F, 0F);
            return;
        }
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            if (w > width || h > height) {
                int nextWidth = Math.max(width, Math.min(target.width, (w + 255) & ~255));
                int nextHeight = Math.max(height, Math.min(target.height, (h + 255) & ~255));
                release();
                width = nextWidth;
                height = nextHeight;
                color = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_LINEAR);
                depth = texture(GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_NEAREST);
            }
            copy(color, w, h);
            copy(depth, w, h);
            shader.setSampler("SceneColor", color);
            shader.setSampler("SceneDepth", depth);
            shader.safeGetUniform("SceneRect").set((float)left, (float)bottom, (float)w, (float)h);
            shader.safeGetUniform("ViewSize").set((float)target.width, (float)target.height);
        } finally {
            GlStateManager._bindTexture(previous);
        }
    }

    private static int texture(int internal, int format, int filter) {
        int id = TextureUtil.generateTextureId();
        GlStateManager._bindTexture(id);
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GlStateManager._texImage2D(GL11.GL_TEXTURE_2D, 0, internal, width, height, 0, format, GL11.GL_FLOAT, null);
        return id;
    }

    private static void copy(int id, int w, int h) {
        GlStateManager._bindTexture(id);
        GlStateManager._glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, left, bottom, w, h);
    }

    private LunarGravity() {}
}
