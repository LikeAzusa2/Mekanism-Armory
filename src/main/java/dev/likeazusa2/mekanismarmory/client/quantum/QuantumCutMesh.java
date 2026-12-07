package dev.likeazusa2.mekanismarmory.client.quantum;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Clips the captured surfaces of a posed entity model in the pose they had when the release plane was
 * frozen, and closes genuinely cut shells with opaque cap triangles.
 *
 * <p>Every retained vertex keeps its interpolated texture coordinates, colour, light and overlay; only the
 * existing {@code 0-2} triangle diagonal of a quad is used, exactly like the source mesh. Caps are flagged with
 * {@link Face#cap()} instead of a sentinel render type so the pure geometry path never has to initialise
 * {@link RenderType}.</p>
 *
 * <p>Captured draw layers are preserved one to one. A layer that repeats the very same geometry (the vanilla
 * EnderDragon eyes pass, an emissive or equipment overlay) keeps all of its own faces, UVs and material, but its
 * coincident contour contribution is dropped by {@link CapDedup} so the cut is not capped twice at the same plane
 * position. Genuinely separate shells, including inflated armour shells, keep their own caps.</p>
 *
 * <p>This class only computes geometry. It stores no client state and is safe to drive from a headless probe.</p>
 */
final class QuantumCutMesh {
    /**
     * {@code OverlayTexture.pack(0, 10)}; duplicated here so loading this class never initialises the
     * client texture class.
     */
    static final int NO_OVERLAY = 0 | 10 << 16;

    private static final double EPSILON = 1.0e-6;
    private static final double WELD = 1.0e-4;
    private static final int MAX_LOOP_VERTICES = 256;
    /** Opaque dark violet used when the dedicated cap shader is unavailable. */
    private static final int CAP_COLOR = 0xff4a3aa8;
    /**
     * Bounded correction for a plane that misses an already captured hitbox. The reference implementation moves
     * the plane silently; the shift is reported through {@link Split#planeOffset()} and never exceeds this
     * distance, so the cut can only be adjusted inside the entity's own bounds.
     */
    private static final double MAX_PLANE_FIT = 0.5;
    /** Bounded number of captured-mesh sections tried before a missed plane fit is abandoned. */
    private static final int MAX_FIT_CANDIDATES = 24;
    /** Two candidate offsets closer than this are considered the same section. */
    private static final double CANDIDATE_TOLERANCE = 1.0e-3;
    private static final int POSITIVE = 1, NEGATIVE = 2, CROSSING = 4;

    private QuantumCutMesh() {
    }

    record Vertex(Vec3 position, int color, float u, float v, int overlay, int light, Vec3 normal) {
    }

    /** {@code type} is the captured render layer; {@code cap} marks generated cut surfaces. */
    record Face(RenderType type, List<Vertex> vertices, boolean cap) {
        static Face source(RenderType type, List<Vertex> vertices) {
            return new Face(type, vertices, false);
        }

        static Face cap(List<Vertex> vertices) {
            return new Face(null, vertices, true);
        }
    }

    /** {@code planeOffset} is the distance the frozen plane had to move along its normal, {@code 0} normally. */
    record Split(List<Face> positive, List<Face> negative, double planeOffset) {
    }

    /**
     * The original entry point, kept unchanged for every existing caller: the requested plane wins, otherwise a
     * missed plane is fitted to the nearest face-interior projection within {@link #MAX_PLANE_FIT}.
     */
    static Split splitModel(List<Face> source, Vec3 point, Vec3 unitNormal) {
        Split exact = split(source, point, unitNormal, 0);
        if (exact != null) return exact;
        return fitNearest(source, point, unitNormal, MAX_PLANE_FIT);
    }

    /** A hitbox includes empty space around the model, so move the plane to the nearest face-interior section. */
    private static Split fitNearest(List<Face> source, Vec3 point, Vec3 unitNormal, double limit) {
        if (!finite(point) || !finite(unitNormal) || unitNormal.lengthSqr() < EPSILON) return null;
        double nearestDistance = Double.POSITIVE_INFINITY;
        double offset = 0;
        for (Face face : source) {
            List<Vertex> vertices = face.vertices();
            if (vertices.size() != 3 && vertices.size() != 4) continue;
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            double sum = 0;
            for (Vertex vertex : vertices) {
                double distance = vertex.position().subtract(point).dot(unitNormal);
                min = Math.min(min, distance);
                max = Math.max(max, distance);
                sum += distance;
            }
            double center = sum / vertices.size();
            if (center - min <= EPSILON || max - center <= EPSILON) continue;
            if (Math.abs(center) < nearestDistance) {
                nearestDistance = Math.abs(center);
                offset = center;
            }
        }
        if (!Double.isFinite(nearestDistance) || Math.abs(offset) > limit) return null;
        return split(source, point.add(unitNormal.scale(offset)), unitNormal, offset);
    }

    /**
     * Production entry point for every captured entity, whatever its entity type, part layout or renderer.
     *
     * <p>The requested plane is always tried first and is accepted verbatim whenever it produces a valid split —
     * including a two-sided cut of open geometry such as a wing membrane, which stays at the requested plane with
     * no fabricated cap. Only a genuine miss falls back: first to the unchanged {@link #splitModel} 0.5-block fit,
     * then to {@link #fitCaptured}, a bounded search derived strictly from the captured mesh itself. Caps are never
     * the reason to move a plane, and no rotation, server data or payload bound is involved.</p>
     */
    static Split splitCapturedModel(List<Face> source, Vec3 point, Vec3 unitNormal) {
        if (!finite(point) || !finite(unitNormal) || unitNormal.lengthSqr() < EPSILON) return null;
        Vec3 normal = unitNormal.normalize();
        Split exact = split(source, point, normal, 0);
        if (exact != null) return exact;
        Split legacy = fitNearest(source, point, normal, MAX_PLANE_FIT);
        if (legacy != null) return legacy;
        return fitCaptured(source, point, normal);
    }

    /**
     * Bounded same-normal fit to the actual captured geometry for a plane that missed it.
     *
     * <p>Only candidate sections whose plane passes strictly through a captured face are considered, nearest
     * first, and only while the signed shift stays inside the captured projected extent along the requested
     * normal — i.e. strictly inside the geometry that was really captured, never outside it. At most
     * {@link #MAX_FIT_CANDIDATES} distinct sections are attempted. The normal is never rotated, and the honest
     * signed shift is reported through {@link Split#planeOffset()}.</p>
     */
    private static Split fitCaptured(List<Face> source, Vec3 point, Vec3 normal) {
        double extent = 0.0;
        List<Double> candidates = new ArrayList<>();
        for (Face face : source) {
            List<Vertex> vertices = face.vertices();
            if (vertices.size() != 3 && vertices.size() != 4) continue;
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            double sum = 0;
            for (Vertex vertex : vertices) {
                double distance = vertex.position().subtract(point).dot(normal);
                min = Math.min(min, distance);
                max = Math.max(max, distance);
                sum += distance;
                if (Double.isFinite(distance)) extent = Math.max(extent, Math.abs(distance));
            }
            double center = sum / vertices.size();
            if (!Double.isFinite(center)) continue;
            // Same face-interior test as the fixed fit: the plane through the centre must cut the captured face.
            if (center - min <= EPSILON || max - center <= EPSILON) continue;
            candidates.add(center);
        }
        if (!(extent > CANDIDATE_TOLERANCE) || candidates.isEmpty()) return null;

        candidates.sort(Comparator.comparingDouble(value -> Math.abs(value)));
        List<Double> tried = new ArrayList<>();
        for (double offset : candidates) {
            if (Math.abs(offset) <= CANDIDATE_TOLERANCE) continue;
            if (Math.abs(offset) > extent) break; // Sorted by distance: every later candidate is outside the mesh.
            if (tooClose(tried, offset)) continue;
            if (tried.size() >= MAX_FIT_CANDIDATES) break;
            tried.add(offset);
            Split fitted = split(source, point.add(normal.scale(offset)), normal, offset);
            if (fitted != null) return fitted;
        }
        return null;
    }

    private static boolean tooClose(List<Double> tried, double offset) {
        for (double previous : tried) {
            if (Math.abs(previous - offset) <= CANDIDATE_TOLERANCE) return true;
        }
        return false;
    }

    static Split split(List<Face> source, Vec3 point, Vec3 unitNormal) {
        return split(source, point, unitNormal, 0);
    }

    private static Split split(List<Face> source, Vec3 point, Vec3 unitNormal, double planeOffset) {
        // One contour group per captured draw layer, in capture order.
        Map<RenderType, List<Face>> layers = new LinkedHashMap<>();
        for (Face face : source) layers.computeIfAbsent(face.type(), type -> new ArrayList<>()).add(face);
        return splitLayers(new ArrayList<>(layers.values()), point, unitNormal, planeOffset);
    }

    /**
     * Layer-aware form of {@link #split(List, Vec3, Vec3)}: every inner list is one captured draw layer. The
     * production capture groups by {@link RenderType}, while a headless probe can hand over coincident layers
     * without constructing client render types; both share this exact clipping and cap path.
     */
    static Split splitLayered(List<List<Face>> layers, Vec3 point, Vec3 unitNormal) {
        return splitLayers(layers, point, unitNormal, 0);
    }

    private static Split splitLayers(List<List<Face>> layers, Vec3 point, Vec3 unitNormal, double planeOffset) {
        if (!finite(point) || !finite(unitNormal) || unitNormal.lengthSqr() < EPSILON) return null;
        Vec3 normal = unitNormal.normalize();
        List<Face> positive = new ArrayList<>();
        List<Face> negative = new ArrayList<>();
        List<Contours> contours = new ArrayList<>(layers.size());
        boolean crossedSurface = false;
        for (List<Face> layer : layers) {
            Contours group = new Contours();
            contours.add(group);
            for (Face face : layer) {
                List<Vertex> vertices = face.vertices();
                if (vertices.size() != 3 && vertices.size() != 4) continue;
                double[] distance = new double[vertices.size()];
                int sides = 0;
                for (int i = 0; i < distance.length; i++) {
                    double value = vertices.get(i).position().subtract(point).dot(normal);
                    if (value > EPSILON) {
                        sides |= POSITIVE;
                        distance[i] = value;
                    } else if (value < -EPSILON) {
                        sides |= NEGATIVE;
                        distance[i] = value;
                    }
                }
                if (sides == 0) {
                    Vec3 a = vertices.get(0).position();
                    Vec3 b = vertices.get(1).position();
                    Vec3 c = vertices.get(2).position();
                    var destination = b.subtract(a).cross(c.subtract(a)).dot(normal) > 0 ? negative : positive;
                    destination.add(face);
                } else if (sides == (POSITIVE | NEGATIVE)) {
                    crossedSurface = true;
                    // Minecraft's quads use the 0-2 diagonal. Clip those same triangles if the quad crosses.
                    clipTriangle(vertices, distance, 0, 1, 2, face, positive, negative, group);
                    if (vertices.size() == 4) {
                        clipTriangle(vertices, distance, 0, 2, 3, face, positive, negative, group);
                    }
                } else {
                    (sides == POSITIVE ? positive : negative).add(face);
                    for (int i = 0; i < distance.length; i++) {
                        int j = (i + 1) % distance.length;
                        if (distance[i] == 0 && distance[j] == 0) {
                            addEdge(group, vertices.get(i), vertices.get(j), sides);
                        }
                    }
                }
            }
        }
        if (positive.isEmpty() || negative.isEmpty()) return null;

        Vec3 reference = Math.abs(normal.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 u = reference.cross(normal).normalize();
        Vec3 v = normal.cross(u);
        CapDedup dedup = new CapDedup();
        int capCount = 0;
        List<Contours> leftovers = new ArrayList<>();
        for (Contours group : contours) {
            // Only a closed loop that really triangulated contributes de-duplication identity: a layer that merely
            // repeats already capped geometry keeps its draw faces but adds no second cap, while a layer whose cut
            // contour stayed open never marks edges that a later complete loop still needs.
            int groupCaps = group.cap(point, u, v, normal, positive, negative, dedup);
            capCount += groupCaps;
            if (groupCaps == 0 || group.hasUncappedEdges()) leftovers.add(group);
        }
        if (leftovers.size() > 1) {
            // Some renderers split one closed shell between materials (or repeat only part of it). Join the layers
            // that still own uncapped contour edges and try those once: a complete shell that was already capped is
            // not a reason to skip another split shell, and an open contour cannot form a loop in the joined graph.
            Contours combined = new Contours();
            for (Contours group : leftovers) group.copyEdgesTo(combined);
            capCount += combined.cap(point, u, v, normal, positive, negative, dedup);
        }
        // Open model layers can be sliced even when their intersection has no closed cap.
        return crossedSurface || capCount > 0 ? new Split(positive, negative, planeOffset) : null;
    }

    private static void clipTriangle(List<Vertex> vertices, double[] distance, int a, int b, int c,
                                     Face face, List<Face> positive, List<Face> negative,
                                     Contours contours) {
        int[] indices = {a, b, c};
        List<Vertex> front = new ArrayList<>(4);
        List<Vertex> back = new ArrayList<>(4);
        List<Vertex> edge = new ArrayList<>(2);
        boolean positiveSide = false;
        boolean negativeSide = false;
        for (int i = 0; i < 3; i++) {
            int current = indices[i];
            int next = indices[(i + 1) % 3];
            Vertex from = vertices.get(current);
            double start = distance[current];
            double end = distance[next];
            if (start >= 0) front.add(from);
            if (start <= 0) back.add(from);
            if (start == 0) edge.add(from);
            positiveSide |= start > 0;
            negativeSide |= start < 0;
            if (start * end < 0) {
                Vertex crossing = interpolate(from, vertices.get(next), start / (start - end));
                front.add(crossing);
                back.add(crossing);
                edge.add(crossing);
            }
        }
        if (positiveSide && front.size() >= 3) positive.add(Face.source(face.type(), front));
        if (negativeSide && back.size() >= 3) negative.add(Face.source(face.type(), back));
        if (edge.size() == 2) {
            int kind = positiveSide && negativeSide ? CROSSING : positiveSide ? POSITIVE : NEGATIVE;
            addEdge(contours, edge.get(0), edge.get(1), kind);
        }
    }

    private static void addEdge(Contours contours, Vertex a, Vertex b, int sides) {
        if (a.position().distanceToSqr(b.position()) <= EPSILON * EPSILON) return;
        contours.add(a, b, sides);
    }

    private static Vertex interpolate(Vertex a, Vertex b, double t) {
        Vertex nearest = t < 0.5 ? a : b;
        return new Vertex(a.position().lerp(b.position(), t), blendColor(a.color(), b.color(), t),
                (float) (a.u() + (b.u() - a.u()) * t), (float) (a.v() + (b.v() - a.v()) * t),
                nearest.overlay(), nearest.light(), a.normal().lerp(b.normal(), t).normalize());
    }

    private static int blendColor(int a, int b, double t) {
        if (a == b) return a;
        int color = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int from = a >>> shift & 255;
            int to = b >>> shift & 255;
            color |= (int) Math.round(from + (to - from) * t) << shift;
        }
        return color;
    }

    private static boolean finite(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    private record Edge(int a, int b) {
        static Edge of(int a, int b) {
            return a < b ? new Edge(a, b) : new Edge(b, a);
        }
    }

    /** Weld cell of a vertex position, quantised by {@link #WELD}; the key of the cap de-duplication. */
    record Cell(long x, long y, long z) implements Comparable<Cell> {
        static Cell of(Vec3 p) {
            return new Cell(Math.round(p.x / WELD), Math.round(p.y / WELD), Math.round(p.z / WELD));
        }

        @Override
        public int compareTo(Cell other) {
            int compared = Long.compare(x, other.x);
            if (compared != 0) return compared;
            compared = Long.compare(y, other.y);
            return compared != 0 ? compared : Long.compare(z, other.z);
        }
    }

    /** Order-independent contour edge between two welded positions, used to recognise repeated geometry. */
    record CanonicalEdge(Cell a, Cell b) {
        static CanonicalEdge of(Vec3 first, Vec3 second) {
            Cell from = Cell.of(first);
            Cell to = Cell.of(second);
            return from.compareTo(to) <= 0 ? new CanonicalEdge(from, to) : new CanonicalEdge(to, from);
        }
    }

    /**
     * Position-based cap de-duplication across captured draw layers.
     *
     * <p>Only the geometric contour contribution is compared: a layer whose whole cut contour was already produced
     * by an earlier layer adds no cap (the vanilla EnderDragon eyes pass, an emissive or equipment overlay that
     * repeats the same model). The layer's own faces, UVs, light and material are untouched, so every original
     * draw surface is still rendered exactly once; genuinely separate shells have different edges and keep their
     * own caps, and opposite winding stays inside {@link Contours}.</p>
     *
     * <p>Production commits an edge set only after a closed loop really produced cap triangles
     * ({@link #cover}), so an open half-contour can never swallow a later complete loop. {@link #covers} lets a
     * duplicate closed loop keep its draw faces without adding a second cap.</p>
     */
    static final class CapDedup {
        private final Set<CanonicalEdge> covered = new HashSet<>();

        /** {@return whether every one of these contour edges was already produced as a real cap loop} */
        boolean covers(Collection<CanonicalEdge> edges) {
            return !edges.isEmpty() && covered.containsAll(edges);
        }

        /** Commits the contour edges of a closed loop that really triangulated. */
        void cover(Collection<CanonicalEdge> edges) {
            covered.addAll(edges);
        }

        /** {@return whether this layer still has to contribute caps} */
        boolean accept(Collection<CanonicalEdge> edges) {
            if (edges.isEmpty()) return true;
            if (covered.containsAll(edges)) return false;
            covered.addAll(edges);
            return true;
        }
    }

    private static final class Contours {
        final List<Vertex> vertices = new ArrayList<>();
        final Map<Cell, Integer> welded = new HashMap<>();
        final Map<Edge, Integer> edges = new LinkedHashMap<>();
        /** Canonical edges of closed loops that really produced cap triangles in this group. */
        final Set<CanonicalEdge> cappedEdges = new HashSet<>();

        void add(Vertex a, Vertex b, int flags) {
            int from = index(a);
            int to = index(b);
            if (from != to) edges.merge(Edge.of(from, to), flags, (left, right) -> left | right);
        }

        void copyEdgesTo(Contours other) {
            edges.forEach((edge, flags) -> other.add(vertices.get(edge.a()), vertices.get(edge.b()), flags));
        }

        /** {@return the canonical geometric edges that can take part in a cap loop} */
        Collection<CanonicalEdge> canonicalEdges() {
            Set<CanonicalEdge> keys = new HashSet<>();
            edges.forEach((edge, flags) -> {
                if ((flags & CROSSING) != 0 || flags == (POSITIVE | NEGATIVE)) {
                    keys.add(CanonicalEdge.of(vertices.get(edge.a()).position(), vertices.get(edge.b()).position()));
                }
            });
            return keys;
        }

        /** {@return whether this group has cap-eligible edges that no closed loop of its own consumed} */
        boolean hasUncappedEdges() {
            if (edges.isEmpty()) return false;
            for (CanonicalEdge edge : canonicalEdges()) {
                if (!cappedEdges.contains(edge)) return true;
            }
            return false;
        }

        int index(Vertex vertex) {
            Cell cell = Cell.of(vertex.position());
            Integer sameCell = welded.get(cell);
            if (sameCell != null) return sameCell;
            for (int x = -1; x <= 1; x++) {
                for (int y = -1; y <= 1; y++) {
                    for (int z = -1; z <= 1; z++) {
                        Integer nearby = welded.get(new Cell(cell.x() + x, cell.y() + y, cell.z() + z));
                        if (nearby != null && vertices.get(nearby).position().distanceToSqr(vertex.position()) <= WELD * WELD) {
                            return nearby;
                        }
                    }
                }
            }
            int index = vertices.size();
            vertices.add(vertex);
            welded.put(cell, index);
            return index;
        }

        int cap(Vec3 point, Vec3 u, Vec3 v, Vec3 normal, List<Face> positive, List<Face> negative,
                CapDedup dedup) {
            List<List<Integer>> neighbors = new ArrayList<>(vertices.size());
            for (int i = 0; i < vertices.size(); i++) neighbors.add(new ArrayList<>(2));
            edges.forEach((edge, flags) -> {
                if ((flags & CROSSING) != 0 || flags == (POSITIVE | NEGATIVE)) {
                    neighbors.get(edge.a).add(edge.b);
                    neighbors.get(edge.b).add(edge.a);
                }
            });

            // Prune open paths from e.g. capes and cutout sheets without spanning the gaps.
            var leaves = new java.util.ArrayDeque<Integer>();
            for (int i = 0; i < neighbors.size(); i++) {
                if (neighbors.get(i).size() == 1) leaves.add(i);
            }
            while (!leaves.isEmpty()) {
                int leaf = leaves.removeFirst();
                if (neighbors.get(leaf).size() != 1) continue;
                int neighbor = neighbors.get(leaf).removeFirst();
                List<Integer> next = neighbors.get(neighbor);
                next.remove(Integer.valueOf(leaf));
                if (next.size() == 1) leaves.add(neighbor);
            }

            int faces = 0;
            boolean[] seen = new boolean[vertices.size()];
            for (int i = 0; i < vertices.size(); i++) {
                if (seen[i] || neighbors.get(i).size() != 2) continue;
                List<FlatVertex> loop = new ArrayList<>();
                List<CanonicalEdge> loopEdges = new ArrayList<>();
                int previous = -1;
                int current = i;
                while (!seen[current] && neighbors.get(current).size() == 2) {
                    seen[current] = true;
                    Vertex source = vertices.get(current);
                    if (loop.size() <= MAX_LOOP_VERTICES) {
                        Vec3 delta = source.position().subtract(point);
                        Vec3 onPlane = source.position().subtract(normal.scale(delta.dot(normal)));
                        loop.add(new FlatVertex(onPlane, delta.dot(u), delta.dot(v), source.light()));
                    }
                    List<Integer> links = neighbors.get(current);
                    int next = links.get(0) != previous ? links.get(0) : links.get(1);
                    loopEdges.add(CanonicalEdge.of(source.position(), vertices.get(next).position()));
                    previous = current;
                    current = next;
                }
                if (current != i || loop.size() > MAX_LOOP_VERTICES) continue;
                List<Triangle> triangles = triangulate(loop);
                if (triangles.isEmpty()) continue;
                // Only a closed loop that really produced cap triangles owns its geometry for de-duplication.
                cappedEdges.addAll(loopEdges);
                if (dedup.covers(loopEdges)) continue;
                dedup.cover(loopEdges);
                for (Triangle triangle : triangles) {
                    FlatVertex a = triangle.a;
                    FlatVertex b = triangle.b;
                    FlatVertex c = triangle.c;
                    Vec3 reverse = normal.scale(-1);
                    negative.add(Face.cap(List.of(a.vertex(normal), b.vertex(normal), c.vertex(normal))));
                    positive.add(Face.cap(List.of(a.vertex(reverse), c.vertex(reverse), b.vertex(reverse))));
                }
                faces += triangles.size();
            }
            return faces;
        }
    }

    private record FlatVertex(Vec3 position, double x, double y, int light) {
        Vertex vertex(Vec3 normal) {
            return new Vertex(position, CAP_COLOR, (float) x, (float) y, NO_OVERLAY, light, normal);
        }
    }

    private record Triangle(FlatVertex a, FlatVertex b, FlatVertex c) {
    }

    private static List<Triangle> triangulate(List<FlatVertex> input) {
        if (input.size() < 3) return List.of();
        List<FlatVertex> polygon = new ArrayList<>(input);
        double area = 0;
        for (int i = 0; i < polygon.size(); i++) {
            FlatVertex a = polygon.get(i);
            FlatVertex b = polygon.get((i + 1) % polygon.size());
            area += a.x * b.y - b.x * a.y;
        }
        if (Math.abs(area) < EPSILON * EPSILON) return List.of();
        if (area < 0) Collections.reverse(polygon);

        List<Triangle> triangles = new ArrayList<>(polygon.size() - 2);
        while (polygon.size() > 3) {
            boolean found = false;
            for (int i = 0; i < polygon.size(); i++) {
                int previous = (i + polygon.size() - 1) % polygon.size();
                int next = (i + 1) % polygon.size();
                FlatVertex a = polygon.get(previous);
                FlatVertex b = polygon.get(i);
                FlatVertex c = polygon.get(next);
                double turn = cross(a, b, c);
                if (Math.abs(turn) <= EPSILON * EPSILON
                        && (b.x - a.x) * (b.x - c.x) + (b.y - a.y) * (b.y - c.y) <= 0) {
                    polygon.remove(i);
                    found = true;
                    break;
                }
                if (turn <= EPSILON * EPSILON) continue;

                boolean clear = true;
                for (int j = 0; j < polygon.size(); j++) {
                    if (j == previous || j == i || j == next) continue;
                    FlatVertex p = polygon.get(j);
                    if (cross(a, b, p) >= 0 && cross(b, c, p) >= 0 && cross(c, a, p) >= 0) {
                        clear = false;
                        break;
                    }
                }
                if (clear) {
                    triangles.add(new Triangle(a, b, c));
                    polygon.remove(i);
                    found = true;
                    break;
                }
            }
            if (!found) return List.of();
        }
        FlatVertex a = polygon.get(0), b = polygon.get(1), c = polygon.get(2);
        if (cross(a, b, c) > EPSILON * EPSILON) triangles.add(new Triangle(a, b, c));
        return triangles;
    }

    private static double cross(FlatVertex a, FlatVertex b, FlatVertex c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }
}
