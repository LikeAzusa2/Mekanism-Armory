package dev.likeazusa2.mekanismarmory.client.pistol;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/** Batch the translucent line work of one HUD layer without flushing per segment. */
public final class HoloInk implements AutoCloseable {
    private final Matrix4f pose;
    private final MultiBufferSource.BufferSource buffers;
    private final VertexConsumer vertices;

    public HoloInk(GuiGraphics gui) {
        gui.flush();
        pose = gui.pose().last().pose();
        buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        vertices = buffers.getBuffer(RenderType.gui());
    }

    void quad(float ax, float ay, float bx, float by, float cx, float cy, float dx, float dy, int color) {
        vertices.addVertex(pose, ax, ay, 0).setColor(color);
        vertices.addVertex(pose, bx, by, 0).setColor(color);
        vertices.addVertex(pose, cx, cy, 0).setColor(color);
        vertices.addVertex(pose, dx, dy, 0).setColor(color);
    }

    public void fill(int x1, int y1, int x2, int y2, int color) {
        rect(Math.min(x1, x2), Math.min(y1, y2), Math.abs(x2 - x1), Math.abs(y2 - y1), color);
    }

    void rect(float x, float y, float w, float h, int color) {
        quad(x, y, x, y + h, x + w, y + h, x + w, y, color);
    }

    public void line(float x1, float y1, float x2, float y2, float width, int color) {
        float dx = x2 - x1, dy = y2 - y1;
        float k = width * .5F / Math.max(.0001F, (float) Math.sqrt(dx * dx + dy * dy));
        float a = -dy * k, b = dx * k;
        quad(x1 + a, y1 + b, x2 + a, y2 + b, x2 - a, y2 - b, x1 - a, y1 - b, color);
    }

    record Cutout(float left, float top, float right, float bottom) {
        boolean contains(float x, float y) {
            return x >= left && x <= right && y >= top && y <= bottom;
        }
    }

    public void arc(float cx, float cy, float r1, float r2, double from, double to, int steps, int color) {
        arc(cx, cy, r1, r2, from, to, steps, color, null);
    }

    void arc(float cx, float cy, float r1, float r2, double from, double to, int steps, int color, @Nullable Cutout gap) {
        float u = (float) Math.cos(from), v = (float) Math.sin(from);
        for (int i = 1; i <= steps; i++) {
            double a = from + (to - from) * i / steps;
            float x = (float) Math.cos(a), y = (float) Math.sin(a);
            if (gap == null || !(gap.contains(cx + r1 * u, cy + r1 * v) || gap.contains(cx + r1 * x, cy + r1 * y))) {
                quad(cx + r1 * u, cy + r1 * v, cx + r1 * x, cy + r1 * y,
                      cx + r2 * x, cy + r2 * y, cx + r2 * u, cy + r2 * v, color);
            }
            u = x;
            v = y;
        }
    }

    @Override
    public void close() {
        buffers.endBatch(RenderType.gui());
    }
}
