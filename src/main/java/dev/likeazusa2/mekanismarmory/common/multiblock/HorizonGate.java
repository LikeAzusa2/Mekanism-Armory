package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.common.horizon.HorizonTransit;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A window belongs to this exact formation, never its inventory cache. */
public final class HorizonGate {
    public final ArmoryMultiblockData data;
    public final ServerLevel level;
    public final BlockPos base;
    public final Vec3 center;
    private final AABB field, nearby;
    private long last = Long.MIN_VALUE, until;
    private int streak;

    HorizonGate(ArmoryMultiblockData data, ServerLevel level) {
        this.data = data;
        this.level = level;
        base = data.getMinPos().offset(LunarArray.RADIUS, 0, LunarArray.RADIUS);
        center = base.above(8).getCenter();
        field = LunarArray.fieldBounds(base);
        nearby = new AABB(center, center).inflate(18);
    }

    void update(boolean full) {
        long now = level.getGameTime();
        if (last == now) return;
        if (last != now - 1 || !data.enabled) close();
        last = now;
        if (full) {
            if (now < until || ++streak >= 600) until = now + 1200;
        } else streak = 0;
        boolean sample = now % 5 == 0;
        if ((!sample && now >= until) || level.players().isEmpty()) return;
        // Avoid allocating a spatial query result for a small integrated world.
        var players = level.players().size() <= 8 ? level.players()
              : level.getEntitiesOfClass(net.minecraft.server.level.ServerPlayer.class, nearby);
        for (var player : players) {
            if (player.distanceToSqr(center) > 18 * 18) continue;
            if (sample) dev.likeazusa2.mekanismarmory.common.codex.CodexEvents.nearby(player, this);
            if (now < until) HorizonTransit.offer(player, this);
        }
    }

    public int fullTicks() { return open() ? 600 : streak; }

    public boolean open() {
        long now = level.getGameTime();
        return data.isFormed() && data.enabled && now < until && last >= now - 1;
    }

    public boolean inside(AABB box) {
        return field.intersects(box) && LunarArray.touchesField(base, box);
    }

    void close() {
        until = 0;
        streak = 0;
    }
}
