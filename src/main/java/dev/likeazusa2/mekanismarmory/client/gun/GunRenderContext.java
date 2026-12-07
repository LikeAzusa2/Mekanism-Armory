package dev.likeazusa2.mekanismarmory.client.gun;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Tracks exactly which player is being rendered right now, so a block-entity-without-level item renderer invoked from inside
 * that player's model can read the animation state of the actual rendered shooter instead of assuming the local player.
 *
 * <p>NeoForge fires {@link RenderPlayerEvent.Pre} immediately before a
 * {@link net.minecraft.client.renderer.entity.player.PlayerRenderer} renders a player and {@link RenderPlayerEvent.Post}
 * immediately after it, so any third-person hand item render that happens in between belongs to that exact player entity.
 *
 * <p>Rendering happens on the client render thread only. Nested player renders are possible (for example a player rendered
 * inside another entity's render), and a single depth counter plus one stored UUID cannot restore the outer player after a
 * nested render of a <em>different</em> player: when the inner {@code Post} fires, the depth is still non-zero and the outer
 * UUID would be lost. A small explicit push/pop stack therefore records each render's player and restores the previous one
 * exactly, so the outer render keeps the correct shooter after any nested render. This stack is scoped to this gun helper
 * only; no shared mixin or other renderer is touched.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class GunRenderContext {

    /** Stack of players currently being rendered, innermost last. */
    private static final Deque<RenderFrame> RENDER_STACK = new ArrayDeque<>();

    private GunRenderContext() {
    }

    @SubscribeEvent
    public static void onRenderPlayerPre(RenderPlayerEvent.Pre event) {
        Player player = event.getEntity();
        //A null entity still pushes a sentinel so the matching Post pops exactly one frame and the outer frame is restored.
        RENDER_STACK.push(new RenderFrame(player == null ? NULL_SENTINEL : player.getUUID(), new HashMap<>()));
    }

    @SubscribeEvent
    public static void onRenderPlayerPost(RenderPlayerEvent.Post event) {
        if (!RENDER_STACK.isEmpty()) {
            RENDER_STACK.pop();
        }
    }

    /**
     * {@return the UUID of the player currently being rendered by a player renderer, or {@code null} outside such a render}.
     */
    @Nullable
    public static UUID currentPlayer() {
        RenderFrame frame = RENDER_STACK.peek();
        UUID top = frame == null ? null : frame.player;
        return top == NULL_SENTINEL ? null : top;
    }

    /** Samples live only for this render, including nested player renders. No state survives into another frame/world. */
    public static <T> void remember(Class<T> type, T sample) {
        RenderFrame frame = RENDER_STACK.peek();
        if (frame != null) frame.samples.put(type, sample);
    }

    @Nullable
    public static <T> T sample(Class<T> type) {
        RenderFrame frame = RENDER_STACK.peek();
        return frame == null ? null : type.cast(frame.samples.get(type));
    }

    private record RenderFrame(UUID player, Map<Class<?>, Object> samples) { }

    /**
     * Sentinel pushed for a null render entity. All-zero UUID is not a real player UUID, so it can never collide with a
     * genuine shooter and is mapped back to {@code null} by {@link #currentPlayer()}.
     */
    private static final UUID NULL_SENTINEL = new UUID(0L, 0L);
}
