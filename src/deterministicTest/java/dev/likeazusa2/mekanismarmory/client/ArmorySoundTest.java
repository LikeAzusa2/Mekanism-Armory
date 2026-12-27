package dev.likeazusa2.mekanismarmory.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.likeazusa2.mekanismarmory.client.audio.ArmorySoundGroup;
import it.unimi.dsi.fastutil.floats.FloatConsumer;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.jar.JarFile;
import net.minecraft.client.sounds.JOrbisAudioStream;

/** Validate the actual shipped resources without opening a world, an audio device or a registry. */
public final class ArmorySoundTest {
    private static final String ROOT = "assets/mekanismarmory/";

    private static JsonObject json(JarFile jar, String name) throws IOException {
        try (var reader = new InputStreamReader(jar.getInputStream(jar.getJarEntry(ROOT + name)), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    public static void main(String[] args) throws IOException {
        try (var jar = new JarFile(args[0])) {
            JsonObject events = json(jar, "sounds.json");
            JsonObject en = json(jar, "lang/en_us.json");
            JsonObject zh = json(jar, "lang/zh_cn.json");
            Set<String> routed = new HashSet<>();
            for (var group : ArmorySoundGroup.values()) {
                require(group == ArmorySoundGroup.MASTER || !group.events.isEmpty(), group.key);
                String label = "gui.mekanismarmory.audio." + group.key;
                require(en.has(label) && zh.has(label), "Missing mixer label " + label);
                for (String event : group.events) {
                    require(routed.add(event) && ArmorySoundGroup.route(event) == group, "Bad routing for " + event);
                }
            }
            require(routed.equals(events.keySet()), "Mismatch between mixer and sounds.json");
            require(ArmorySoundGroup.gain(100, 100) == 1 && ArmorySoundGroup.gain(50, 40) == .2F
                  && ArmorySoundGroup.gain(100, 0) == 0 && ArmorySoundGroup.gain(0, 100) == 0, "Mixer levels");
            Set<String> checked = new HashSet<>();
            float loudest = 0;
            for (String key : events.keySet()) {
                var event = events.getAsJsonObject(key);
                var subtitle = event.get("subtitle").getAsString();
                require(subtitle.equals("subtitles.mekanismarmory." + key), key);
                require(en.has(subtitle) && !en.get(subtitle).getAsString().isBlank(), "English " + subtitle);
                require(zh.has(subtitle) && !zh.get(subtitle).getAsString().isBlank(), "Chinese " + subtitle);
                var sounds = event.getAsJsonArray("sounds");
                require(!sounds.isEmpty(), "No clips for " + key);
                for (var element : sounds) {
                    String id = element.getAsJsonObject().get("name").getAsString();
                    require(id.startsWith("mekanismarmory:"), id);
                    String path = id.substring(id.indexOf(':') + 1);
                    // Mekanism SoundHandler's position map is populated only for tile.* events.
                    require(!path.startsWith("machine/") || key.startsWith("tile."), "Untracked machine loop " + key);
                    String name = ROOT + "sounds/" + path + ".ogg";
                    if (checked.add(name)) loudest = Math.max(loudest, decode(jar, name));
                }
            }
            require(!checked.isEmpty(), "Empty sound bank");
            jar.stream().map(e -> e.getName()).filter(n -> n.startsWith(ROOT + "sounds/") && n.endsWith(".ogg"))
                  .forEach(n -> require(checked.contains(n), "Unused sound " + n));
            System.out.println("Armory audio: " + events.size() + " translated events, " + checked.size()
                  + " mono Vorbis files, maximum JOrbis peak " + loudest);
        }
    }

    private static float decode(JarFile jar, String name) throws IOException {
        var entry = jar.getJarEntry(name);
        require(entry != null, "Missing " + name);
        try (var stream = jar.getInputStream(entry); var decoder = new JOrbisAudioStream(stream)) {
            require(decoder.getFormat().getChannels() == 1, "Positional sounds require mono: " + name);
            var samples = new Samples();
            while (decoder.readChunk(samples)) {
                // Check the decoder's float samples before conversion to clamped signed shorts.
            }
            require(samples.peak > .01F && samples.peak < 1F, name + " invalid peak " + samples.peak);
            return samples.peak;
        }
    }

    private static final class Samples implements FloatConsumer {
        float peak;
        @Override public void accept(float value) {
            peak = Math.max(peak, Math.abs(value));
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
