package dev.likeazusa2.mekanismarmory.client.multiblock;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

/** Immutable parametric geometry, built once; five floats per vertex (position and local UV). */
final class IndustrialFieldMesh {
    static final IndustrialFieldMesh TORUS = surface(96, 12, 0);
    static final IndustrialFieldMesh TUBE = surface(64, 16, 1);
    static final IndustrialFieldMesh SPHERE = surface(64, 32, 2);
    static final IndustrialFieldMesh DISK = surface(96, 12, 3);
    private final float[] vertices;
    private IndustrialFieldMesh(float[] vertices) { this.vertices = vertices; }
    private static IndustrialFieldMesh surface(int columns, int rows, int shape) {
        float[] vertices = new float[columns * rows * 4 * 5]; int offset = 0;
        int[] du = {0, 1, 1, 0}, dv = {0, 0, 1, 1};
        for (int x = 0; x < columns; x++) for (int y = 0; y < rows; y++) for (int corner = 0; corner < 4; corner++) {
            float u = (x + du[corner]) / (float) columns, v = (y + dv[corner]) / (float) rows;
            double a = u * Math.PI * 2, b = v * Math.PI * 2;
            double px, py, pz;
            if (shape == 0) { double radius = 1.45 + 0.23 * Math.cos(b); px = Math.cos(a) * radius; py = Math.sin(b) * 0.23; pz = Math.sin(a) * radius; }
            else if (shape == 1) { px = (v - 0.5) * 6.8; py = Math.cos(a) * 0.28; pz = Math.sin(a) * 0.28; }
            else if (shape == 2) { double latitude = (v - 0.5) * Math.PI; px = Math.cos(a) * Math.cos(latitude); py = Math.sin(latitude); pz = Math.sin(a) * Math.cos(latitude); }
            else { double radius = 0.52 + v * 1.1; px = Math.cos(a) * radius; py = Math.sin(a * 3 + v * 4) * 0.035; pz = Math.sin(a) * radius; }
            vertices[offset++] = (float) px; vertices[offset++] = (float) py; vertices[offset++] = (float) pz;
            vertices[offset++] = u; vertices[offset++] = v;
        }
        return new IndustrialFieldMesh(vertices);
    }
    void draw(VertexConsumer out, PoseStack.Pose pose, float intensity, boolean disk) {
        int alpha = Math.clamp((int)(intensity * 255), 0, 255);
        for (int i = 0; i < vertices.length; i += 5) {
            out.addVertex(pose, vertices[i], vertices[i+1], vertices[i+2]).setColor(disk ? 255 : 0, 255, 255, alpha)
                  .setUv(vertices[i+3], vertices[i+4]);
        }
    }
}

