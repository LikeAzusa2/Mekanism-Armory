package dev.likeazusa2.mekanismarmory.common.codex;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.horizon.HorizonTransit;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaArmorItem;
import dev.likeazusa2.mekanismarmory.common.omega.OmegaEnergy;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryOmegaModules;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Four append-only node masks. A borrowed device may have independent verification without a manufacture record. */
public final class CodexProgress {
    private static final DeferredRegister<AttachmentType<?>> TYPES =
          DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, MekanismArmory.MOD_ID);
    public static final java.util.function.Supplier<AttachmentType<CompoundTag>> DATA =
          TYPES.register("field_codex", () -> AttachmentType.builder(() -> new CompoundTag()).serialize(CompoundTag.CODEC)
                .copyHandler((tag, holder, provider) -> tag.copy()).copyOnDeath().build());

    public static void register(IEventBus bus) { TYPES.register(bus); }

    private static final String FOUND = "discoveries", MADE = "made", VERIFIED = "verified", UNREAD = "unread";
    private static final List<String> MASKS = List.of(FOUND, MADE, VERIFIED, UNREAD);
    private final CompoundTag tag;
    private final ServerPlayer owner;
    private boolean restoring;

    public CodexProgress(ServerPlayer player) {
        owner = player;
        tag = player.getData(DATA);
    }

    private boolean mark(String key, long bits) {
        long before = tag.getLong(key);
        if ((before & bits) == bits) return false;
        tag.putLong(key, before | bits);
        tag.putLong(UNREAD, tag.getLong(UNREAD) | bits);
        return true;
    }

    public boolean discover(String id) {
        long bits = CodexIndex.bit(id);
        if (id.startsWith("ch4_")) bits |= CodexIndex.bit("ch4_multiblock_basics");
        if (!mark(FOUND, bits)) return false;
        if (tag.getBoolean("initialized") && !id.startsWith("ch6_")) CodexEvents.notice(owner, id);
        return true;
    }

    private boolean milestone(String key, String id) {
        long bit = CodexIndex.bit(id);
        if (bit == 0 || (tag.getLong(key) & bit) != 0) return false;
        discover(id);
        mark(key, bit);
        if (!restoring && !id.equals("ch1_intro") && (!id.startsWith("ch6_") || arrivedAlready())) {
            tag.putLong("milestones", tag.getLong("milestones") | bit);
            tag.putString("recent", id);
        }
        return true;
    }

    boolean manufacture(String id) {
        return milestone(MADE, id);
    }

    public boolean verify(String id) {
        return milestone(VERIFIED, id);
    }

    boolean item(String path, boolean crafted) {
        String node = CodexIndex.node(path);
        if (node.isEmpty() || node.startsWith("ch6_")) return false;
        if (node.equals("ch1_intro")) return crafted && manufacture(node);
        boolean change = (path.equals("dark_matter_seed") || path.equals("enriched_dark_matter")) && signal(1);
        // Related modules and components reveal the parent entry, but don't count as a finished weapon or megastructure.
        boolean complete = crafted && !node.startsWith("ch4_") && (!path.startsWith("module_") || node.startsWith("ch5_"))
              && !node.equals("ch3_electrolysis") && !node.equals("ch3_distill_rotary") && !path.endsWith("_tier_installer");
        return (complete ? manufacture(node) : discover(node)) || change;
    }

    public int signal() { return tag.getInt("signal"); }

    public boolean signal(int value) {
        if (value <= signal()) return false;
        tag.putInt("signal", value);
        if (value >= 3) discover("ch6_anomaly");
        if (value >= 4) discover("ch6_crossing");
        if (value >= 5) {
            discover("ch6_dimension");
            discover("ch6_outpost");
            discover("ch6_signal");
        }
        return true;
    }

    boolean fullLoad() {
        if (tag.getBoolean("fullLoad")) return false;
        tag.putBoolean("fullLoad", true);
        return true;
    }

    private boolean arrivedAlready() {
        // The first release wrote crossing verification on arrival, signal 4 alone only meant a ready suit.
        return signal() >= 5 || (tag.getLong(VERIFIED) & CodexIndex.bit("ch6_crossing")) != 0
              || (tag.getLong(FOUND) & CodexIndex.bit("ch6_dimension")) != 0;
    }

    boolean equipment(ServerPlayer player) {
        boolean full = true, changed = false;
        for (var slot : OmegaEnergy.ORDER) {
            var piece = player.getItemBySlot(slot);
            boolean worn = piece.getItem() instanceof OmegaArmorItem armor && armor.getType().getSlot() == slot;
            full &= worn;
            if (worn) changed |= discover("ch5_omega_suit");
        }
        if (full) {
            changed |= verify("ch5_omega_suit");
            changed |= discover("ch5_full_kit");
        }
        for (var kind : OmegaModule.Kind.values()) {
            var module = ArmoryOmegaModules.installed(player, kind);
            if (module != null) {
                String node = CodexIndex.node("module_" + kind.moduleId());
                changed |= module.isEnabled() && kind != OmegaModule.Kind.VECTOR_FOLD ? verify(node) : discover(node);
            }
        }
        if (full && HorizonTransit.missing(player) == 0) {
            changed |= verify("ch5_full_kit");
            if (signal() >= 3) changed |= signal(4);
        }
        return changed;
    }

    void initialize(ServerPlayer player) {
        restoring = !tag.getBoolean("initialized");
        verify("ch1_intro");
        if (restoring) {
            var inv = player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) item(CodexIndex.path(inv.getItem(i)), false);
            for (var advancement : player.server.getAdvancements().getAllAdvancements()) {
                var key = advancement.id();
                if (!key.getNamespace().equals(MekanismArmory.MOD_ID) || !key.getPath().startsWith("armory/")
                      || !player.getAdvancements().getOrStartProgress(advancement).isDone()) continue;
                String id = key.getPath().substring(7);
                switch (id) {
                    case "silent_ring" -> signal(5);
                    case "beyond_the_horizon" -> arrived();
                    case "omega", "omega_suit", "helmet_hud" -> discover("ch5_omega_suit");
                    case "omega_fire_control" -> discover("ch5_tactical_servo");
                    case "lunar_array" -> discover("ch4_lunar");
                    case "fusion_reactor" -> discover("ch4_fusion");
                    case "corona" -> discover("ch4_corona");
                    case "condenser" -> discover("ch4_condenser");
                    case "focus_coil", "synthesis_array" -> discover("ch4_synthesis");
                    case "industrial_alloys" -> discover("ch1_alloys_branch");
                    case "radiant_alloy", "resonant_alloy", "phase_alloy", "singularity_alloy" -> discover("ch3_tier_alloys");
                    case "radiant_pipeline" -> discover("ch3_pipes");
                    case "wireless" -> discover("ch3_wireless");
                    case "wide_scan" -> discover("ch2_pistol");
                    case "ballistics", "canisters", "casings", "magazine", "nullpoint", "rounds", "star_pulse", "starpiercer" -> discover("ch2_ammo_craft");
                    default -> item(id, false);
                }
            }
            var old = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound("mekanismarmory:horizon");
            if (old.getBoolean("archive")) signal(5);
            if (signal() >= 5) tag.putBoolean("shown", true);
        }
        if (arrivedAlready() || player.level().dimension() == HorizonTransit.LEVEL) arrived();
        equipment(player);
        tag.putBoolean("initialized", true);
        restoring = false;
    }

    void arrived() {
        signal(4);
        discover("ch6_dimension");
        verify("ch6_anomaly");
        verify("ch6_crossing");
        verify("ch6_dimension");
        discover("ch6_outpost");
        if (signal() >= 5) verify("ch6_signal");
        tag.putBoolean("shown", true);
    }

    boolean browse(boolean value) {
        if (tag.getBoolean("browse") == value) return false;
        tag.putBoolean("browse", value);
        return true;
    }

    boolean read(String id) {
        long unread = tag.getLong(UNREAD);
        long bit = CodexIndex.bit(id);
        if (tag.getBoolean("browse") || (unread & bit) == 0) return false;
        tag.putLong(UNREAD, unread & ~bit);
        return true;
    }

    public CompoundTag snapshot() {
        var out = new CompoundTag();
        for (String key : MASKS) {
            long bits = tag.getLong(key);
            var list = new ListTag();
            while (bits != 0) {
                int index = Long.numberOfTrailingZeros(bits);
                if (index < CodexIndex.IDS.size()) list.add(StringTag.valueOf(CodexIndex.IDS.get(index)));
                bits &= bits - 1;
            }
            out.put(key, list);
        }
        boolean arrived = arrivedAlready();
        out.putBoolean("arrived", arrived);
        out.putBoolean("fullLoad", signal() >= 3 || tag.getBoolean("fullLoad"));
        long pending = tag.getLong(UNREAD) & tag.getLong("milestones");
        String recent = tag.getString("recent");
        if ((pending & CodexIndex.bit(recent)) == 0) {
            recent = "";
            for (int i = CodexIndex.IDS.size() - 1; i > 0; --i) {
                String candidate = CodexIndex.IDS.get(i);
                if ((pending & (1L << i)) != 0 && (arrived || !candidate.startsWith("ch6_"))) {
                    recent = candidate;
                    break;
                }
            }
        }
        out.putString("recent", recent);
        out.putInt("signal", signal());
        out.putBoolean("browse", tag.getBoolean("browse"));
        CodexEvents.appendMachine(owner, out);
        return out;
    }

    CompoundTag opening(String path) {
        var out = snapshot();
        out.putString("target", path);
        if (signal() >= 3 && !tag.getBoolean("shown")) {
            out.putBoolean("reveal", true);
            tag.putBoolean("shown", true);
        }
        return out;
    }
}
