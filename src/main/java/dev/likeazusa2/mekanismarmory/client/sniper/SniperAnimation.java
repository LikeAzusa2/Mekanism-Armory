package dev.likeazusa2.mekanismarmory.client.sniper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.sniper.SniperPhase;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** glTF absolute local TRS evaluator. LINEAR quaternion channels use shortest-path SLERP, never Euler interpolation. */
public final class SniperAnimation {
    public static final List<String> PARTS = List.of("fixed", "bolt", "magazine", "spent_case", "charge_fill", "charge_ready");
    private static final Matrix4f CENTER = new Matrix4f().translation(0.5F, 0.5F, 0.5F);
    private static final Matrix4f UNCENTER = new Matrix4f().translation(-0.5F, -0.5F, -0.5F);
    private static Data data;

    private SniperAnimation() { }

    public static SimplePreparableReloadListener<Data> reloadListener() {
        return new SimplePreparableReloadListener<>() {
            @Override
            protected Data prepare(ResourceManager manager, ProfilerFiller profiler) {
                try (Reader reader = manager.openAsReader(MekanismArmory.id("animations/meka_sniper.json"))) {
                    return parse(JsonParser.parseReader(reader).getAsJsonObject());
                } catch (IOException | RuntimeException exception) {
                    throw new IllegalStateException("Cannot load the formal Meka sniper animation conversion", exception);
                }
            }

            @Override
            protected void apply(Data prepared, ResourceManager manager, ProfilerFiller profiler) {
                data = prepared;
            }
        };
    }

    /** Read-only presentation sample for rendering and the native QA harness. No packet or gameplay mutation occurs. */
    public static Frame sample(UUID shooter, ItemStack stack, float partialTick, boolean firstPerson) {
        if (data == null) return Frame.unavailable();
        if (shooter == null) return evaluate("idle", 0, null, 0, 0, false, 1);
        SniperPhase phase = SniperClientState.phaseFor(shooter, stack, partialTick);
        double equip = SniperView.equipSeconds(shooter, stack, partialTick);
        double seconds = SniperClientState.phaseElapsedTicksFor(shooter, stack, partialTick) / 20;
        String clip = switch (phase) {
            case CHARGING, CHARGED -> "charge_up";
            case FIRE -> "fire";
            case BOLT -> "bolt_cycle";
            case RELOAD_TACTICAL, RELOAD_LOOSE, RELOAD_FILL_SWAP -> "reload_tactical";
            case RELOAD_EMPTY -> "reload_empty";
            default -> "idle";
        };
        float releaseAmount = 1;
        boolean cancelledRelease = false;
        if (phase == SniperPhase.RELOAD_LOOSE || phase == SniperPhase.RELOAD_FILL_SWAP) {
            var state = SniperClientState.serverStateFor(shooter, stack);
            if (state != null) seconds = 2.4 * dev.likeazusa2.mekanismarmory.common.weapon.LoadingTimeline.poseProgress(seconds * 20,
                  state.durationTicks(), state.plannedRounds(), 24, 8);
        }
        if (phase == SniperPhase.CHARGING || phase == SniperPhase.CHARGED) {
            seconds = 1.5 * SniperClientState.chargeProgressFor(shooter, stack, partialTick);
        } else if (clip.equals("idle")) {
            SniperClientState.Release release = SniperClientState.releaseFor(shooter, stack, partialTick);
            if (release != null && phase == SniperPhase.IDLE && release.from() > 0) {
                clip = "charge_release";
                seconds = (SniperClientState.clientTicks(partialTick) - release.startTick()) / 20;
                releaseAmount = release.from();
                cancelledRelease = true;
            } else if (equip < data.clips.get("equip").duration) {
                clip = "equip";
                seconds = equip;
            } else {
                seconds = SniperClientState.clientTicks(partialTick) / 20 % data.clips.get("idle").duration;
            }
        }
        float ads = SniperView.adsFor(shooter, stack, partialTick);
        String adsClip = (ads > 0 || SniperView.entering(shooter))
              ? (SniperView.entering(shooter) ? "ads_in" : "ads_out") : null;
        double adsTime = SniperView.entering(shooter) ? ads * 0.25 : (1 - ads) * 0.25;
        Frame frame = evaluate(clip, seconds, adsClip, adsTime, ads, cancelledRelease, releaseAmount);
        if (SniperClientState.reloading(phase)) frame.visibility.put("spent_case", false);
        return frame;
    }

    /** Direct absolute source-clip sample for numeric/resource QA; does not change live presentation state. */
    public static Frame sampleClip(String clip, double seconds) {
        return data == null ? Frame.unavailable() : evaluate(clip, seconds, null, 0, 0, false, 1);
    }

    private static Frame evaluate(String clipName, double seconds, String adsClipName, double adsTime, float ads,
                                  boolean cancelledRelease, float releaseAmount) {
        Data source = data;
        Clip clip = source.clips.get(clipName);
        if (clip == null) throw new IllegalArgumentException("Unknown sniper clip " + clipName);
        double time = Math.clamp(seconds, 0, clip.duration);
        Local[] local = source.nodes.stream().map(Local::new).toArray(Local[]::new);
        for (Track track : clip.tracks) track.apply(local[track.node], time);
        if (cancelledRelease) {
            local[source.parts.get("charge_fill")].scale.z *= releaseAmount;
            local[source.parts.get("charge_ready")].scale.zero();
        }
        Matrix4f adsRoot = new Matrix4f();
        if (adsClipName != null) {
            Local adsLocal = new Local(source.nodes.get(source.root));
            for (Track track : source.clips.get(adsClipName).tracks) {
                if (track.node == source.root) track.apply(adsLocal, adsTime);
            }
            adsRoot = adsLocal.matrix();
        }
        Matrix4f[] world = new Matrix4f[local.length];
        for (int i = 0; i < local.length; i++) world(i, local, world, source, adsRoot);
        Map<String, Matrix4f> deltas = new LinkedHashMap<>();
        Map<String, Boolean> visible = new LinkedHashMap<>();
        for (String part : PARTS) {
            int node = source.parts.get(part);
            Vector3f scale = local[node].scale;
            // Hidden scales are discrete visibility, never blended with another phase or sent to a singular normal matrix.
            boolean show = scale.x > 0 && scale.y > 0 && scale.z > 0;
            visible.put(part, show);
            // OBJ is already in construction-rest WORLD blocks. C bridges the NeoForge +0.5 baked centre exactly once.
            deltas.put(part, new Matrix4f(CENTER).mul(world[node]).mul(source.inverseConstruction[node]).mul(UNCENTER));
        }
        return new Frame(clipName, time, ads, deltas, visible,
              world[source.primary].transformPosition(new Vector3f()), world[source.support].transformPosition(new Vector3f()));
    }

    private static Matrix4f world(int i, Local[] local, Matrix4f[] world, Data source, Matrix4f adsRoot) {
        if (world[i] != null) return world[i];
        int parent = source.nodes.get(i).parent;
        Matrix4f transform = local[i].matrix();
        if (i == source.root) transform = new Matrix4f(adsRoot).mul(transform);
        return world[i] = parent < 0 ? transform : new Matrix4f(world(parent, local, world, source, adsRoot)).mul(transform);
    }

    private static Data parse(JsonObject json) {
        if (json.get("format").getAsInt() != 1 || !json.get("units").getAsString().equals("blocks")) {
            throw new IllegalArgumentException("Unsupported sniper animation resource");
        }
        List<Node> nodes = new ArrayList<>();
        Map<String, Integer> names = new HashMap<>();
        for (JsonElement entry : json.getAsJsonArray("nodes")) {
            JsonObject n = entry.getAsJsonObject();
            String name = n.get("name").getAsString();
            if (names.put(name, nodes.size()) != null) throw new IllegalArgumentException("Duplicate node " + name);
            nodes.add(new Node(n.get("parent").getAsInt(), vector(n.getAsJsonArray("translation")),
                  quaternion(n.getAsJsonArray("rotation")), vector(n.getAsJsonArray("scale"))));
        }
        Map<String, Integer> parts = new LinkedHashMap<>();
        for (String part : PARTS) parts.put(part, json.getAsJsonObject("parts").get(part).getAsInt());
        Matrix4f[] rest = new Matrix4f[nodes.size()];
        byte[] visiting = new byte[nodes.size()];
        for (int i = 0; i < rest.length; i++) construction(i, nodes, rest, visiting);
        Matrix4f[] inverse = Arrays.stream(rest).map(m -> new Matrix4f(m).invert()).toArray(Matrix4f[]::new);
        Map<String, Clip> clips = new HashMap<>();
        for (var entry : json.getAsJsonObject("clips").entrySet()) {
            JsonObject c = entry.getValue().getAsJsonObject();
            List<Track> tracks = new ArrayList<>();
            for (JsonElement element : c.getAsJsonArray("channels")) {
                JsonObject t = element.getAsJsonObject();
                float[] times = numbers(t.getAsJsonArray("times"));
                float[][] values = new float[times.length][];
                JsonArray inputValues = t.getAsJsonArray("values");
                if (inputValues.size() != times.length) throw new IllegalArgumentException("Track size mismatch");
                for (int i = 0; i < times.length; i++) {
                    if (i > 0 && times[i] <= times[i - 1]) throw new IllegalArgumentException("Unsorted animation times");
                    values[i] = numbers(inputValues.get(i).getAsJsonArray());
                }
                String interpolation = t.get("interpolation").getAsString();
                if (!interpolation.equals("LINEAR") && !interpolation.equals("STEP")) throw new IllegalArgumentException(interpolation);
                tracks.add(new Track(t.get("node").getAsInt(), t.get("path").getAsString(),
                      interpolation.equals("STEP"), times, values));
            }
            clips.put(entry.getKey(), new Clip(c.get("duration").getAsDouble(), List.copyOf(tracks)));
        }
        for (String clip : List.of("idle","equip","ads_in","ads_out","fire","bolt_cycle","reload_tactical","reload_empty","charge_up","charge_release")) {
            if (!clips.containsKey(clip)) throw new IllegalArgumentException("Missing clip " + clip);
        }
        return new Data(List.copyOf(nodes), parts, clips, inverse, names.get("root"),
              names.get("primary_hand_target_point"), names.get("support_hand_target_point"));
    }

    private static Matrix4f construction(int i, List<Node> nodes, Matrix4f[] world, byte[] visiting) {
        if (world[i] != null) return world[i];
        if (visiting[i] != 0) throw new IllegalArgumentException("Cyclic sniper hierarchy");
        visiting[i] = 1;
        Node node = nodes.get(i);
        // Construction scales are ONE even where the exported default display is hidden. Never invert hidden scale zero.
        Matrix4f transform = new Matrix4f().translation(node.translation).rotate(node.rotation);
        world[i] = node.parent < 0 ? transform : new Matrix4f(construction(node.parent, nodes, world, visiting)).mul(transform);
        return world[i];
    }

    private static float[] numbers(JsonArray array) {
        float[] result = new float[array.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = array.get(i).getAsFloat();
            if (!Float.isFinite(result[i])) throw new IllegalArgumentException("Non-finite animation value");
        }
        return result;
    }

    private static Vector3f vector(JsonArray value) { float[] a = numbers(value); return new Vector3f(a[0], a[1], a[2]); }
    private static Quaternionf quaternion(JsonArray value) { float[] a = numbers(value); return new Quaternionf(a[0],a[1],a[2],a[3]).normalize(); }

    public static final class Frame {
        private final String clipName;
        private final double timeSeconds;
        private final float ads;
        private final Map<String, Matrix4f> transforms;
        private final Map<String, Boolean> visibility;
        private final Vector3f primary, support;

        Frame(String clipName, double timeSeconds, float ads, Map<String, Matrix4f> transforms, Map<String, Boolean> visibility,
              Vector3f primary, Vector3f support) {
            this.clipName = clipName; this.timeSeconds = timeSeconds; this.ads = ads; this.transforms = transforms;
            this.visibility = visibility; this.primary = primary; this.support = support;
        }
        static Frame unavailable() { return new Frame("unavailable",0,0,Map.of(),Map.of(),new Vector3f(),new Vector3f()); }
        public String clipName() { return clipName; }
        public double timeSeconds() { return timeSeconds; }
        public float adsProgress() { return ads; }
        public Matrix4f partTransform(String part) { return new Matrix4f(transforms.getOrDefault(part, new Matrix4f())); }
        public Vector3f handTarget(boolean primaryHand) { return new Vector3f(primaryHand ? primary : support); }
        public boolean visible(String part) { return visibility.getOrDefault(part, false); }
    }

    public static final class Data {
        final List<Node> nodes;
        final Map<String, Integer> parts;
        final Map<String, Clip> clips;
        final Matrix4f[] inverseConstruction;
        final int root, primary, support;
        Data(List<Node> nodes, Map<String,Integer> parts, Map<String,Clip> clips, Matrix4f[] inverseConstruction, int root, int primary, int support) {
            this.nodes=nodes; this.parts=parts; this.clips=clips; this.inverseConstruction=inverseConstruction;
            this.root=root; this.primary=primary; this.support=support;
        }
    }
    private record Node(int parent, Vector3f translation, Quaternionf rotation, Vector3f scale) { }
    private record Clip(double duration, List<Track> tracks) { }

    private static final class Local {
        final Vector3f translation, scale;
        final Quaternionf rotation;
        Local(Node rest) { translation = new Vector3f(rest.translation); rotation = new Quaternionf(rest.rotation); scale = new Vector3f(rest.scale); }
        Matrix4f matrix() { return new Matrix4f().translationRotateScale(translation, rotation, scale); }
    }

    private record Track(int node, String path, boolean step, float[] times, float[][] values) {
        void apply(Local local, double seconds) {
            int low = 0, high = times.length - 1;
            while (low < high) { int middle = (low + high + 1) >>> 1; if (times[middle] <= seconds) low = middle; else high = middle - 1; }
            int next = Math.min(low + 1, times.length - 1);
            float alpha = step || next == low ? 0 : (float) Math.clamp((seconds - times[low]) / (times[next] - times[low]), 0, 1);
            float[] a = values[low], b = values[next];
            if (path.equals("rotation")) {
                local.rotation.set(a[0],a[1],a[2],a[3]).normalize().slerp(new Quaternionf(b[0],b[1],b[2],b[3]).normalize(), alpha);
            } else {
                Vector3f target = path.equals("translation") ? local.translation : local.scale;
                target.set(a[0],a[1],a[2]).lerp(new Vector3f(b[0],b[1],b[2]), alpha);
            }
        }
    }
}
