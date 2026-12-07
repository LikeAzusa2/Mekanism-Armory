package dev.likeazusa2.mekanismarmory.client.disintegration;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

/** CPU surface tessellation and clipping. No shader, texture or Minecraft singleton is initialized here. */
public final class DisintegrationGeometry {
    public static final int MAX_PATCHES = 16_384;
    private DisintegrationGeometry() {}

    public record Vertex(Vec3 position, int color, float u, float v, int overlay, int light, Vec3 normal) {
        public Vertex interpolate(Vertex b, double t) {
            return new Vertex(position.lerp(b.position, t), lerpColor(color, b.color, t),
                    (float)(u + (b.u - u) * t), (float)(v + (b.v - v) * t),
                    lerpPacked(overlay, b.overlay, t), lerpPacked(light, b.light, t), normal.lerp(b.normal, t).normalize());
        }
    }
    public record Face(RenderType material, int part, List<Vertex> vertices) {}
    public record Sample(Vertex vertex, double field) {
        Sample interpolate(Sample b, double t) {
            return new Sample(vertex.interpolate(b.vertex, t), field + (b.field - field) * t);
        }
    }
    public record Patch(RenderType material, int part, List<Sample> vertices) {
        public Vec3 center() {
            return vertices.get(0).vertex.position.add(vertices.get(1).vertex.position)
                    .add(vertices.get(2).vertex.position).scale(1.0 / 3);
        }
        public double field() { return (vertices.get(0).field + vertices.get(1).field + vertices.get(2).field) / 3; }
    }

    /** A bounded uniform subdivision preserves the original quad's 0-2 diagonal and interpolates every attribute. */
    public static List<Patch> patches(List<Face> faces, long seed) {
        int triangles = faces.stream().mapToInt(f -> f.vertices.size() - 2).sum();
        if (triangles <= 0 || triangles > MAX_PATCHES) return List.of();
        int budgetSubdivision = Math.max(1, Math.min(8, (int)Math.sqrt((double)MAX_PATCHES / triangles)));
        List<Patch> patches = new ArrayList<>();
        for (Face face : faces) {
            for (int i = 1; i + 1 < face.vertices.size(); i++) {
                Vertex a = face.vertices.get(0), b = face.vertices.get(i), c = face.vertices.get(i + 1);
                double edge = Math.max(a.position.distanceTo(b.position), Math.max(a.position.distanceTo(c.position),
                        b.position.distanceTo(c.position)));
                int n = Math.max(1, Math.min(budgetSubdivision, (int)Math.ceil(edge / 0.18)));
                for (int row = 0; row < n; row++) {
                    for (int col = 0; col < n - row; col++) {
                        Vertex p = bary(a, b, c, row, col, n);
                        Vertex q = bary(a, b, c, row + 1, col, n);
                        Vertex r = bary(a, b, c, row, col + 1, n);
                        add(patches, face, p, q, r, seed);
                        if (row + col + 1 < n) {
                            add(patches, face, q, bary(a, b, c, row + 1, col + 1, n), r, seed);
                        }
                    }
                }
            }
        }
        return List.copyOf(patches);
    }

    private static Vertex bary(Vertex a, Vertex b, Vertex c, int row, int col, int n) {
        double sum = (double)(row + col) / n;
        return sum == 0 ? a : a.interpolate(b.interpolate(c, (double)col / (row + col)), sum);
    }

    private static void add(List<Patch> out, Face f, Vertex a, Vertex b, Vertex c, long seed) {
        if (b.position.subtract(a.position).cross(c.position.subtract(a.position)).lengthSqr() < 1.0e-18) return;
        out.add(new Patch(f.material, f.part, List.of(new Sample(a, field(a.position, seed)),
                new Sample(b, field(b.position, seed)), new Sample(c, field(c.position, seed)))));
    }

    /** The exact same local surface point uses the same field across skin, emissive and equipment passes. */
    public static double field(Vec3 point, long seed) {
        return 0.04 + 0.92 * (noise(point.scale(3.6), seed) * 0.72
                + noise(point.scale(8.3), seed ^ 0x632be59bd9b4e019L) * 0.28);
    }

    private static double noise(Vec3 p, long seed) {
        int x = (int)Math.floor(p.x), y = (int)Math.floor(p.y), z = (int)Math.floor(p.z);
        double fx = smooth(p.x - x), fy = smooth(p.y - y), fz = smooth(p.z - z), result = 0;
        for (int i = 0; i < 8; i++) {
            int dx = i & 1, dy = i >> 1 & 1, dz = i >> 2 & 1;
            long h = mix(seed ^ (x + dx) * 0x9e3779b97f4a7c15L ^ (y + dy) * 0xc2b2ae3d27d4eb4fL
                    ^ (z + dz) * 0x165667b19e3779f9L);
            result += (h >>> 11) * 0x1.0p-53 * (dx == 0 ? 1 - fx : fx)
                    * (dy == 0 ? 1 - fy : fy) * (dz == 0 ? 1 - fz : fz);
        }
        return result;
    }

    public static long mix(long h) {
        h = (h ^ h >>> 30) * 0xbf58476d1ce4e5b9L;
        h = (h ^ h >>> 27) * 0x94d049bb133111ebL;
        return h ^ h >>> 31;
    }
    private static double smooth(double t) { return t * t * (3 - 2 * t); }

    public static double threshold(double age) { return Math.clamp((age - 20) / 50, 0, 1); }

    /** Keep only real surface on one side of the noise isocontour. Alpha remains the captured material's alpha. */
    public static List<Sample> clip(List<Sample> polygon, double threshold, boolean above) {
        if (polygon.isEmpty()) return List.of();
        List<Sample> out = new ArrayList<>(5);
        Sample a = polygon.getLast();
        boolean insideA = above ? a.field >= threshold : a.field <= threshold;
        for (Sample b : polygon) {
            boolean insideB = above ? b.field >= threshold : b.field <= threshold;
            if (insideA != insideB) {
                out.add(a.interpolate(b, (threshold - a.field) / (b.field - a.field)));
            }
            if (insideB) out.add(b);
            a = b; insideA = insideB;
        }
        return out;
    }

    private static int lerpColor(int a, int b, double t) {
        int result = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            result |= (int)Math.round((a >>> shift & 255) + ((b >>> shift & 255) - (a >>> shift & 255)) * t) << shift;
        }
        return result;
    }
    private static int lerpPacked(int a, int b, double t) {
        return (int)Math.round((a & 65535) + ((b & 65535) - (a & 65535)) * t)
                | (int)Math.round((a >>> 16) + ((b >>> 16) - (a >>> 16)) * t) << 16;
    }
}
