package dev.likeazusa2.mekanismarmory.common.transmitter.routing;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** Only user-editable settings. Port identities, contents and counters never come from the client. */
public final class PipeConfig {
    public boolean enabled, wireless;
    public String frequency = "";
    public int buffer, temp;
    public boolean hot = true;
    public long reserve;
    public final Port[] ports = new Port[6];
    public final List<Rule> rules = new ArrayList<>();

    public PipeConfig() {
        Arrays.setAll(ports, i -> new Port());
    }

    public static final class Port {
        public int mode, redstone, priority;
        public long limit;
        public String name = "", group = "";
    }

    public static final class Rule {
        public int faces = 63, strategy;
        public String filter = "", overflow = "";
        public boolean blacklist;
        public CompoundTag exact = new CompoundTag();
        // Server-side compiled samples live only as long as this immutable, applied ruleset.
        net.minecraft.world.item.ItemStack exactSample;
        ResourceLocation key;
        public long keep, min, max;
        public final List<String> targets = new ArrayList<>();
        public final List<Integer> weights = new ArrayList<>();
    }

    public CompoundTag write() {
        var data = new CompoundTag();
        data.putBoolean("enabled", enabled);
        data.putBoolean("wireless", wireless);
        data.putString("frequency", frequency);
        data.putInt("buffer", buffer);
        data.putLong("reserve", reserve);
        data.putBoolean("hot", hot);
        data.putInt("temp", temp);
        var sides = new ListTag();
        for (Port port : ports) {
            var p = new CompoundTag();
            p.putInt("mode", port.mode);
            p.putInt("redstone", port.redstone);
            p.putInt("priority", port.priority);
            p.putLong("limit", port.limit);
            p.putString("name", port.name);
            p.putString("group", port.group);
            sides.add(p);
        }
        data.put("ports", sides);
        var filters = new ListTag();
        for (Rule rule : rules) {
            var r = new CompoundTag();
            r.putInt("faces", rule.faces);
            r.putInt("strategy", rule.strategy);
            r.putString("filter", rule.filter);
            r.putString("overflow", rule.overflow);
            r.putBoolean("blacklist", rule.blacklist);
            r.put("exact", rule.exact.copy());
            r.putLong("keep", rule.keep);
            r.putLong("min", rule.min);
            r.putLong("max", rule.max);
            var targets = new ListTag();
            rule.targets.forEach(id -> targets.add(StringTag.valueOf(id)));
            r.put("targets", targets);
            r.putIntArray("weights", rule.weights);
            filters.add(r);
        }
        data.put("rules", filters);
        return data;
    }

    public static PipeConfig read(CompoundTag data) {
        var config = new PipeConfig();
        config.enabled = data.getBoolean("enabled");
        config.wireless = data.getBoolean("wireless");
        config.frequency = text(data.getString("frequency"),24);
        config.buffer = number(data.getInt("buffer"), 64);
        config.reserve = nonnegative(data.getLong("reserve"));
        config.hot = !data.contains("hot") || data.getBoolean("hot");
        config.temp = number(data.getInt("temp"), Integer.MAX_VALUE);
        var ports = data.getList("ports", Tag.TAG_COMPOUND);
        if (ports.size() > 6) throw new IllegalArgumentException("ports");
        for (int i = 0; i < ports.size(); i++) {
            var p = ports.getCompound(i);
            Port port = config.ports[i];
            port.mode = number(p.getInt("mode"), 5);
            port.redstone = number(p.getInt("redstone"), 3);
            port.priority = number(p.getInt("priority"), 9);
            port.limit = nonnegative(p.getLong("limit"));
            port.name = text(p.getString("name"), 24);
            port.group = text(p.getString("group"), 24);
        }
        var rules = data.getList("rules", Tag.TAG_COMPOUND);
        if (rules.size() > 16) throw new IllegalArgumentException("rules");
        for (var entry : rules) {
            var r = (CompoundTag) entry;
            var rule = new Rule();
            rule.faces = number(r.getInt("faces"), 63);
            rule.strategy = number(r.getInt("strategy"), 6);
            rule.filter = text(r.getString("filter"), 128);
            if (!rule.filter.isEmpty() && ResourceLocation.tryParse(rule.filter.startsWith("#")
                  ? rule.filter.substring(1) : rule.filter) == null) throw new IllegalArgumentException("filter");
            if (!rule.filter.isEmpty()) rule.key = ResourceLocation.parse(rule.filter.startsWith("#") ? rule.filter.substring(1) : rule.filter);
            rule.overflow = text(r.getString("overflow"), 64);
            rule.blacklist = r.getBoolean("blacklist");
            rule.exact = r.getCompound("exact").copy();
            rule.keep = nonnegative(r.getLong("keep"));
            rule.min = nonnegative(r.getLong("min"));
            rule.max = nonnegative(r.getLong("max"));
            var targets = r.getList("targets", Tag.TAG_STRING);
            if (targets.size() > 16) throw new IllegalArgumentException("targets");
            int[] weights = r.getIntArray("weights");
            for (int i = 0; i < targets.size(); i++) {
                rule.targets.add(text(targets.getString(i), 64));
                rule.weights.add(i < weights.length ? Math.max(1, number(weights[i], 100)) : 1);
            }
            config.rules.add(rule);
        }
        return config;
    }

    private static String text(String s, int max) {
        if (s.length() > max || s.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("text");
        return s.strip();
    }

    private static int number(int n, int max) {
        if (n < 0 || n > max) throw new IllegalArgumentException("range");
        return n;
    }

    private static long nonnegative(long n) {
        if (n < 0) throw new IllegalArgumentException("negative");
        return n;
    }
}
