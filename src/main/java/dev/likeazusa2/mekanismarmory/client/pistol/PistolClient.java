package dev.likeazusa2.mekanismarmory.client.pistol;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.client.sniper.SniperControls;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponMuzzleEffects;
import dev.likeazusa2.mekanismarmory.client.weapon.WeaponReloadInput;
import dev.likeazusa2.mekanismarmory.common.entity.StarPulse;
import dev.likeazusa2.mekanismarmory.common.item.MekaPistolItem;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork.Intent;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork.Key;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork.Mark;
import dev.likeazusa2.mekanismarmory.common.network.PistolNetwork.State;
import dev.likeazusa2.mekanismarmory.common.pistol.PistolScan;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/** Client animation clocks never grant marks or modify the real magazine. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT)
public final class PistolClient {
    private static final Map<Integer, View> VIEWS = new HashMap<>();
    private static ClientLevel world;
    private static LocalPlayer player;
    private static long sequence;
    private static long clock;
    private static int selected = -1;
    private static boolean attackDown;
    private static boolean valid;
    private static long equipped;

    private PistolClient() {
    }

    enum Feedback { FLYING, HIT, STOP }

    public static final class View {
        private State state;
        private long arrived;
        private long fired = -100;
        private long transition;
        private float previous;
        private final long[] locked = new long[PistolScan.MAX_SLOTS];
        private final long[] feedbackUntil = new long[PistolScan.MAX_SLOTS];
        private final Feedback[] feedback = new Feedback[PistolScan.MAX_SLOTS];

        private final long[] visibilityTick = new long[PistolScan.MAX_SLOTS];
        private final int[] targets = new int[PistolScan.MAX_SLOTS];
        private final boolean[] visible = new boolean[PistolScan.MAX_SLOTS];

        private View() {
            Arrays.fill(locked, -100);
            Arrays.fill(visibilityTick, -1);
        }

        // Keep the original three cells at rest. Pack sparse slots without changing server identities.
        int panelSlots() {
            int slots = 0;
            for (var mark : state.marks()) slots |= 1 << mark.slot();
            for (int i = 0; i < PistolScan.MAX_SLOTS; i++) {
                if (feedback(i) != null) slots |= 1 << i;
            }
            for (int i = 0; Integer.bitCount(slots) < PistolScan.BASE_SLOTS; i++) slots |= 1 << i;
            return slots;
        }

        public State state() { return state; }

        Feedback feedback(int slot) {
            return feedbackUntil[slot] > clock ? feedback[slot] : null;
        }

        void finish(int slot, boolean hit) {
            if (slot < 0 || slot >= PistolScan.MAX_SLOTS || feedback(slot) != Feedback.FLYING) return;
            feedback[slot] = hit ? Feedback.HIT : Feedback.STOP;
            feedbackUntil[slot] = clock + 5;
        }

        boolean visible(Mark mark, LivingEntity entity) {
            int i = mark.slot();
            if (visibilityTick[i] != clock || targets[i] != entity.getId()) {
                visibilityTick[i] = clock;
                targets[i] = entity.getId();
                visible[i] = PistolScan.visible(player, entity);
            }
            return visible[i];
        }

        public float elapsed(float partial) {
            return clock - arrived + partial;
        }

        public float reload(float partial) {
            return state.duration() == 0 ? 0 : Mth.clamp((state.elapsed() + elapsed(partial)) / state.duration(), 0, 1);
        }

        public float scan(float partial) {
            return Mth.lerp(Mth.clamp((clock - transition + partial) / 4F, 0, 1), previous, state.scanning() ? 1 : 0);
        }

        public float kick(float partial) {
            float t = clock - fired + partial;
            return t < 4 ? (float) Math.sin(Math.min(1, t / .75) * Math.PI / 2) * (1 - t / 4) : 0;
        }

        public float flash(int slot, float partial) {
            return Math.max(0, 1 - (clock - locked[slot] + partial) / 2F);
        }
    }

    @Nullable
    public static View view(Player owner) {
        View v = VIEWS.get(owner.getId());
        if (v == null || owner == player && v.state.selected() != owner.getInventory().selected) return null;
        return v;
    }

    public static float draw(float partial) {
        return 1 - Mth.clamp((clock - equipped + partial) / 5F, 0, 1);
    }

    public static void receive(State state) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        reconcile(mc);
        boolean own = state.playerId() == mc.player.getId();
        if (own && (!(mc.player.getMainHandItem().getItem() instanceof MekaPistolItem)
              || state.selected() != mc.player.getInventory().selected)) return;
        View v = VIEWS.computeIfAbsent(state.playerId(), id -> new View());
        if (v.state != null && state.sequence() <= v.state.sequence()) return;
        if (v.state == null || v.state.scanning() != state.scanning()) {
            v.previous = v.state == null ? 0 : v.scan(0);
            v.transition = clock;
        }
        int previousLights = v.state == null ? 0 : v.state.lights();
        int added = state.lights() & ~previousLights;
        if (own && added != 0) {
            for (int i = 0; i < PistolScan.MAX_SLOTS; i++) {
                if ((added & 1 << i) == 0) continue;
                v.locked[i] = clock;
                v.feedbackUntil[i] = 0;
            }
            // A scan can acquire multiple marks at once. Keep all reticles, but give the player one cue.
            mc.player.playSound(ArmorySounds.PISTOL_LOCK.get(), .32F, .94F + .055F * Integer.bitCount(state.lights()));
        }
        if (state.shot() != 0) {
            v.fired = clock;
            int slot = state.shot() - 1;
            if (own && slot < PistolScan.MAX_SLOTS) {
                v.feedback[slot] = Feedback.FLYING;
                v.feedbackUntil[slot] = clock + StarPulse.LIFETIME + StarPulse.AFTERGLOW;
            }
            if (mc.level.getEntity(state.playerId()) instanceof Player shooter) {
                WeaponMuzzleEffects.pistolShot(shooter.getUUID());
            }
        }
        v.state = state;
        v.arrived = clock;
    }

    private static void reconcile(Minecraft mc) {
        if (mc.level != world || mc.player != player) {
            VIEWS.clear();
            world = mc.level;
            player = mc.player;
            valid = false;
            selected = -1;
            attackDown = mc.options.keyAttack.isDown();
        }
    }

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        reconcile(mc);
        clock++;
        if (world == null || player == null) return;
        if (!VIEWS.isEmpty()) VIEWS.entrySet().removeIf(e -> {
            View v = e.getValue();
            return clock - v.arrived > (v.state.scanning() ? 100 : v.state.duration() + 12)
                  || !(world.getEntity(e.getKey()) instanceof Player owner)
                  || !(owner.getMainHandItem().getItem() instanceof MekaPistolItem);
        });
        boolean held = player.getMainHandItem().getItem() instanceof MekaPistolItem;
        int slot = held ? player.getInventory().selected : -1;
        boolean context = held && SniperControls.validContext(mc, player);
        boolean down = mc.options.keyAttack.isDown();
        if (valid && (!context || selected != slot)) {
            if (!WeaponReloadInput.blocksAttack()) send(Key.CANCEL, -1);
            VIEWS.remove(player.getId());
        }
        if (selected != slot) {
            equipped = clock;
            attackDown = down;
        }
        selected = slot;
        valid = context;
        if (context && !WeaponReloadInput.blocksAttack() && down && !attackDown) fire();
        attackDown = down || held && !context && WeaponReloadInput.physicalDown(mc.options.keyAttack);
    }

    @SubscribeEvent
    public static void onUseItem(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem()) return;
        var owner = Minecraft.getInstance().player;
        if (owner != null && owner.getMainHandItem().getItem() instanceof MekaPistolItem
              && (WeaponReloadInput.blocksAttack() || reloading(owner))) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (Minecraft.getInstance().options.keyAttack.matches(event.getKey(), event.getScanCode())) attack(event.getAction());
    }

    @SubscribeEvent
    public static void onMouse(InputEvent.MouseButton.Post event) {
        if (Minecraft.getInstance().options.keyAttack.matchesMouse(event.getButton())) attack(event.getAction());
    }

    // A press and release may both arrive between two ticks, including during native item use.
    private static void attack(int action) {
        if (action == GLFW.GLFW_RELEASE) {
            attackDown = false;
            return;
        }
        if (action != GLFW.GLFW_PRESS || attackDown) return;
        attackDown = true;
        Minecraft mc = Minecraft.getInstance();
        if (valid && player != null && mc.player == player && mc.level == world && selected == player.getInventory().selected
              && player.getMainHandItem().getItem() instanceof MekaPistolItem && SniperControls.validContext(mc, player)
              && !WeaponReloadInput.blocksAttack()) fire();
    }

    public static int seatedRounds(Player owner) {
        View v = view(owner);
        if (v == null || v.state().duration() == 0) return -1;
        var pose = PistolAnimation.sample(owner, 0);
        return pose.count() == 0 ? -1 : PistolAnimation.seated(pose.feed());
    }

    public static boolean reloading(Player owner) {
        View v = view(owner);
        return v != null && v.state().duration() != 0;
    }

    private static void fire() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode != null && mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
        View v = view(player);
        if (v != null && v.state().duration() != 0) return;
        boolean marked = v != null && (v.state().lights() != 0 || v.state().marks().stream().anyMatch(m -> m.ticks() == PistolScan.LOST));
        send(marked ? Key.FIRE_MARKED : Key.FIRE, -1);
    }

    public static void beginReload() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (mc.player.isUsingItem() && mc.gameMode != null) mc.gameMode.releaseUsingItem(mc.player);
        send(Key.CANCEL, -1);
        attackDown = mc.options.keyAttack.isDown();
    }

    public static void reload(int spare) {
        send(Key.RELOAD, spare);
    }

    private static void send(Key key, int spare) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.getConnection() != null) {
            PacketDistributor.sendToServer(new Intent(key, mc.player.getInventory().selected, spare, ++sequence));
        }
    }
}
