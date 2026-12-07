package dev.likeazusa2.mekanismarmory.common.network;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server-thread transaction facade. This owns presentation only; native death remains the caller's decision. */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class DisintegrationVisuals {
    private static final Map<LivingEntity, Pending> PENDING = new IdentityHashMap<>();
    private static long sequence;
    private static final int MAX_PENDING = 64;

    private DisintegrationVisuals() {}

    /** Capture must be announced before the native death/removal packets. Zero means no presentation was prepared. */
    public static long prepare(LivingEntity target, Vec3 direction) {
        if (target == null || !(target.level() instanceof ServerLevel level) || target.isRemoved()) return 0;
        Pending previous = PENDING.remove(target);
        if (previous != null) send(previous, DisintegrationPayload.Stage.CANCEL);
        if (PENDING.size() >= MAX_PENDING) return 0;
        if (!DisintegrationPayload.finite(direction) || direction.lengthSqr() < 1.0e-8) direction = new Vec3(0, 1, 0);
        direction = direction.normalize();
        long id = ++sequence;
        if (id <= 0) throw new IllegalStateException("Disintegration sequence exhausted");
        long tick = level.getGameTime();
        long seed = target.getUUID().getMostSignificantBits() ^ Long.rotateLeft(target.getUUID().getLeastSignificantBits(), 19)
                ^ tick * 0x9e3779b97f4a7c15L ^ id;
        DisintegrationPayload payload = new DisintegrationPayload(DisintegrationPayload.Stage.PREPARE,
                level.dimension().location(), target.getId(), target.getUUID(), id, tick, seed, target.position(), direction);
        // Freeze recipients before death: a synchronously removed entity has no tracking set when COMMIT is sent.
        List<ServerPlayer> recipients = List.copyOf(level.getPlayers(p -> p.distanceToSqr(target) <= 256.0 * 256.0));
        Pending pending = new Pending(level, payload, recipients);
        PENDING.put(target, pending);
        send(pending, DisintegrationPayload.Stage.PREPARE);
        return id;
    }

    public static void commit(LivingEntity target, long id) { terminal(target, id, DisintegrationPayload.Stage.COMMIT); }
    public static void cancel(LivingEntity target, long id) { terminal(target, id, DisintegrationPayload.Stage.CANCEL); }

    private static void terminal(LivingEntity target, long id, DisintegrationPayload.Stage stage) {
        Pending p = PENDING.get(target);
        if (p == null || id <= 0 || p.payload.sequence() != id) return;
        PENDING.remove(target);
        // Removal on confirmed death is allowed; changing dimension/UUID is not.
        send(p, target.level() == p.level && target.getUUID().equals(p.payload.uuid())
                ? stage : DisintegrationPayload.Stage.CANCEL);
    }

    private static void send(Pending p, DisintegrationPayload.Stage stage) {
        for (ServerPlayer player : p.recipients) {
            if (player.level() == p.level && !player.hasDisconnected()) {
                PacketDistributor.sendToPlayer(player, p.payload.withStage(stage));
            }
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var iterator = PENDING.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Pending p = entry.getValue();
            if (p.level.getServer() == event.getServer() && (entry.getKey().level() != p.level
                    || entry.getKey().isRemoved() || p.level.getGameTime() - p.payload.startTick() > 20)) {
                iterator.remove();
                send(p, DisintegrationPayload.Stage.CANCEL);
            }
        }
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) { PENDING.clear(); }

    private record Pending(ServerLevel level, DisintegrationPayload payload, List<ServerPlayer> recipients) {}
}
