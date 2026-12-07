package dev.likeazusa2.mekanismarmory.client.disintegration;

import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationCapture.Mesh;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationCapture.Part;
import dev.likeazusa2.mekanismarmory.client.disintegration.DisintegrationGeometry.Face;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Fixed 20 Hz / four substep articulated rigid bodies, with zero gravity and damped free joint motion. */
public final class DisintegrationRig {
    public static final int MAX_BODIES = 96;
    private static final double DT = 0.25;
    private static final int ITERATIONS = 8;
    private final List<Body> bodies = new ArrayList<>();
    private final List<Joint> joints = new ArrayList<>();
    private final int[] bodyForPart;
    private final boolean degraded;
    private int ticks;

    public interface Terrain {
        Vec3 move(AABB box, Vec3 delta);
        boolean free(AABB box);
    }
    public static final Terrain EMPTY = new Terrain() {
        public Vec3 move(AABB box, Vec3 delta) { return delta; }
        public boolean free(AABB box) { return true; }
    };
    public record Joint(int parent, int child, Vec3 parentAnchor, Vec3 childAnchor, float maxAngle) {}

    public DisintegrationRig(Mesh mesh, Vec3 origin, Vec3 impulse, long seed, boolean dragon) {
        bodyForPart = new int[mesh.parts().size()];
        Arrays.fill(bodyForPart, -1);
        Map<Integer, List<Vec3>> points = new HashMap<>();
        for (Face face : mesh.faces()) {
            if (face.part() >= 0 && face.part() < bodyForPart.length) {
                List<Vec3> group = points.computeIfAbsent(face.part(), ignored -> new ArrayList<>());
                face.vertices().forEach(v -> group.add(v.position()));
            }
        }
        degraded = points.size() < 2 || points.size() > MAX_BODIES;
        if (degraded) {
            List<Vec3> all = new ArrayList<>();
            mesh.faces().forEach(f -> f.vertices().forEach(v -> all.add(v.position())));
            bodies.add(new Body("generic_whole_model", all, origin, impulse, seed));
            Arrays.fill(bodyForPart, 0);
            return;
        }
        List<Integer> sourcePart = new ArrayList<>();
        for (int part = 0; part < bodyForPart.length; part++) {
            List<Vec3> group = points.get(part);
            if (group == null || group.isEmpty()) continue;
            bodyForPart[part] = bodies.size();
            sourcePart.add(part);
            bodies.add(new Body(mesh.parts().get(part).name(), group, origin, impulse,
                    DisintegrationGeometry.mix(seed + bodies.size())));
        }
        int root = 0;
        for (int b = 0; b < bodies.size(); b++) {
            if (bodies.get(b).name.equals("body") || bodies.get(b).name.equals("torso")) { root = b; break; }
            if (bodies.get(b).volume() > bodies.get(root).volume()) root = b;
        }
        int[] parents = new int[bodies.size()];
        Arrays.fill(parents, root);
        parents[root] = -1;
        for (int b = 0; b < bodies.size(); b++) {
            if (b == root) continue;
            int parent = mesh.parts().get(sourcePart.get(b)).parent();
            int depth = 0;
            while (parent >= 0 && parent < bodyForPart.length && bodyForPart[parent] < 0 && depth++ < MAX_BODIES) {
                parent = mesh.parts().get(parent).parent();
            }
            if (parent >= 0 && parent < bodyForPart.length && bodyForPart[parent] >= 0 && bodyForPart[parent] != b) {
                parents[b] = bodyForPart[parent];
            }
        }
        if (dragon) dragonChains(parents, root);
        for (int b = 0; b < bodies.size(); b++) {
            if (b == root) continue;
            // An attachment can never create a cycle back through an outer render wrapper.
            int parent = parents[b], next = parent, depth = 0;
            while (next >= 0 && next != b && depth++ < bodies.size()) next = parents[next];
            if (next == b || depth >= bodies.size()) parent = root;
            Part p = mesh.parts().get(sourcePart.get(b));
            Vec3 anchor = origin.add(p.pivot());
            Body child = bodies.get(b), owner = bodies.get(parent);
            float angle = child.name.startsWith("tail_") ? 0.45F : child.name.startsWith("neck_") ? 0.65F
                    : child.name.contains("wing") ? 1.5F : child.name.contains("foot") ? 0.8F : 1.25F;
            joints.add(new Joint(parent, b, anchor.subtract(owner.position), anchor.subtract(child.position), angle));
        }
    }

    /** Native DragonModel renders five neck and twelve tail instances using the same neck ModelPart. */
    private void dragonChains(int[] parents, int root) {
        int neck = root, tail = root, segment = 0, head = -1;
        for (int i = 0; i < bodies.size(); i++) {
            Body b = bodies.get(i);
            if (b.name.equals("head")) head = i;
            if (!b.name.equals("neck")) continue;
            if (segment < 5) {
                b.name = "neck_" + segment; parents[i] = neck; neck = i;
            } else {
                b.name = "tail_" + (segment - 5); parents[i] = tail; tail = i;
            }
            segment++;
        }
        if (head >= 0 && neck != root) parents[head] = neck;
    }

    public void tick(Terrain terrain) {
        if (ticks++ >= 80) return;
        for (Body body : bodies) { body.previous = body.position; body.previousRotation.set(body.rotation); }
        for (int substep = 0; substep < 4; substep++) {
            List<Quaternionf> oldRotations = new ArrayList<>(bodies.size());
            for (Body body : bodies) {
                oldRotations.add(new Quaternionf(body.rotation));
                body.velocity = body.velocity.scale(0.989).add(0, 0.00055, 0);
                if (body.velocity.lengthSqr() > 0.04) body.velocity = body.velocity.normalize().scale(0.2);
                body.angular.mul(0.992F);
                body.rotation.rotateXYZ((float)(body.angular.x * DT), (float)(body.angular.y * DT),
                        (float)(body.angular.z * DT)).normalize();
                if (!terrain.free(body.bounds())) body.rotation.set(oldRotations.getLast());
                Vec3 wanted = body.velocity.scale(DT);
                Vec3 allowed = terrain.move(body.bounds(), wanted);
                body.position = body.position.add(allowed);
                if (allowed.distanceToSqr(wanted) > 1.0e-12) {
                    body.velocity = new Vec3(Math.abs(allowed.x - wanted.x) > 1.0e-7 ? 0 : body.velocity.x,
                            Math.abs(allowed.y - wanted.y) > 1.0e-7 ? 0 : body.velocity.y,
                            Math.abs(allowed.z - wanted.z) > 1.0e-7 ? 0 : body.velocity.z).scale(0.85);
                    body.angular.mul(0.88F);
                }
            }
            for (int iteration = 0; iteration < ITERATIONS; iteration++) {
                for (Joint joint : joints) solve(joint, terrain);
            }
            for (int i = 0; i < bodies.size(); i++) {
                Body body = bodies.get(i);
                if (!terrain.free(body.bounds())) { body.rotation.set(oldRotations.get(i)); body.angular.mul(0.8F); }
            }
        }
    }

    private void solve(Joint joint, Terrain terrain) {
        Body parent = bodies.get(joint.parent), child = bodies.get(joint.child);
        Quaternionf relative = new Quaternionf(parent.rotation).conjugate().mul(child.rotation).normalize();
        float angle = 2 * (float)Math.acos(Math.clamp(Math.abs(relative.w), 0, 1));
        if (angle > joint.maxAngle) {
            if (relative.w < 0) relative.set(-relative.x, -relative.y, -relative.z, -relative.w);
            Quaternionf limited = new Quaternionf().slerp(relative, joint.maxAngle / angle);
            child.rotation.set(parent.rotation).mul(limited).normalize();
            child.angular.mul(0.97F);
        }
        Vec3 a = parent.position.add(rotate(parent.rotation, joint.parentAnchor));
        Vec3 b = child.position.add(rotate(child.rotation, joint.childAnchor));
        Vec3 error = b.subtract(a);
        double weight = parent.inverseMass / (parent.inverseMass + child.inverseMass);
        parent.position = parent.position.add(terrain.move(parent.bounds(), error.scale(weight)));
        child.position = child.position.add(terrain.move(child.bounds(), error.scale(weight - 1)));
    }

    public int bodyFor(int part) { return part >= 0 && part < bodyForPart.length && bodyForPart[part] >= 0 ? bodyForPart[part] : 0; }
    public int closestBody(Vec3 localPoint) {
        int closest = 0;
        for (int i = 1; i < bodies.size(); i++) {
            if (bodies.get(i).center.distanceToSqr(localPoint) < bodies.get(closest).center.distanceToSqr(localPoint)) closest = i;
        }
        return closest;
    }
    public Body body(int index) { return bodies.get(index); }
    public List<Body> bodies() { return List.copyOf(bodies); }
    public List<Joint> joints() { return List.copyOf(joints); }
    public boolean degraded() { return degraded; }
    public double maxJointError() {
        double error = 0;
        for (Joint j : joints) {
            Body a = bodies.get(j.parent), b = bodies.get(j.child);
            error = Math.max(error, a.position.add(rotate(a.rotation, j.parentAnchor))
                    .distanceTo(b.position.add(rotate(b.rotation, j.childAnchor))));
        }
        return error;
    }
    public static Vec3 rotate(Quaternionf rotation, Vec3 v) {
        Vector3f r = rotation.transform(new Vector3f((float)v.x, (float)v.y, (float)v.z));
        return new Vec3(r.x, r.y, r.z);
    }

    public static final class Body {
        private String name;
        private final Vec3 center;
        private final Vec3 half;
        private final double inverseMass;
        private Vec3 position, previous, velocity;
        private final Quaternionf rotation = new Quaternionf(), previousRotation = new Quaternionf();
        private final Vector3f angular;

        Body(String name, List<Vec3> points, Vec3 origin, Vec3 impulse, long seed) {
            this.name = name;
            double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
            double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
            for (Vec3 p : points) {
                minX = Math.min(minX, p.x); minY = Math.min(minY, p.y); minZ = Math.min(minZ, p.z);
                maxX = Math.max(maxX, p.x); maxY = Math.max(maxY, p.y); maxZ = Math.max(maxZ, p.z);
            }
            center = new Vec3((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2);
            half = new Vec3(Math.max(0.0125, (maxX - minX) / 2), Math.max(0.0125, (maxY - minY) / 2),
                    Math.max(0.0125, (maxZ - minZ) / 2));
            position = previous = origin.add(center);
            inverseMass = 1 / Math.max(0.1, volume());
            velocity = impulse.scale(0.035).add(0, 0.012, 0);
            angular = new Vector3f(component(seed), component(seed + 1), component(seed + 2));
        }
        private static float component(long seed) {
            return (float)((DisintegrationGeometry.mix(seed) >>> 11) * 0x1.0p-53 - 0.5) * 0.12F;
        }
        double volume() { return half.x * half.y * half.z * 8; }
        public String name() { return name; }
        public Vec3 center() { return center; }
        public Vec3 position(float partial) { return previous.lerp(position, partial); }
        public Quaternionf rotation(float partial) { return new Quaternionf(previousRotation).slerp(rotation, partial); }
        public Vec3 transform(Vec3 local, float partial) {
            return position(partial).add(rotate(rotation(partial), local.subtract(center)));
        }
        public AABB bounds() {
            // Conservative rotated box: no triangle/world mutation and no sphere collision proxy.
            double x = 0, y = 0, z = 0;
            for (int i = 0; i < 8; i++) {
                Vec3 p = rotate(rotation, new Vec3((i & 1) == 0 ? -half.x : half.x,
                        (i & 2) == 0 ? -half.y : half.y, (i & 4) == 0 ? -half.z : half.z));
                x = Math.max(x, Math.abs(p.x)); y = Math.max(y, Math.abs(p.y)); z = Math.max(z, Math.abs(p.z));
            }
            return new AABB(position.x - x, position.y - y, position.z - z, position.x + x, position.y + y, position.z + z);
        }
    }
}
