package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.combat.QuantumExecutionDeathLogic;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.PartEntity;

/** One spatial query per operating structure per pulse. No per-block tickers or client damage. */
public final class IndustrialFieldHazard {
    private static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE,
          MekanismArmory.id("industrial_field"));
    private static final int PERIOD = 2;
    // Mekanism 10.7: fusion plasma hits for 50,000. SPS hits for joules received / 1,000.
    private static final float PLASMA_DAMAGE = 50_000F;
    private static final int BURN_SECONDS = 5;
    private final AABB[] channels;

    private final AABB interior;
    private final BlockPos lunarBase;
    private ArmoryMultiblockData sourceArray;
    private static final java.util.Map<IndustrialFieldHazard, ResourceKey<Level>> ACTIVE = new java.util.WeakHashMap<>();

    public static boolean unsafe(ServerLevel level, AABB box) {
        for (var entry : ACTIVE.entrySet()) {
            IndustrialFieldHazard field = entry.getKey();
            if (field != null && entry.getValue() == level.dimension() && field.nextPulse >= level.getGameTime() - 1
                  && field.nextPulse <= level.getGameTime() + PERIOD && field.interior.intersects(box) && field.touches(box)) return true;
        }
        return false;
    }
    private final BlockPos coronaCenter;
    private final boolean rotated;
    private long nextPulse = Long.MIN_VALUE;

    IndustrialFieldHazard(ArmoryMultiblockData data) {
        BlockPos min = data.getMinPos();
        rotated = data.rotated;
        channels = null;
        if (data.kind == MegastructureKind.CORONA) {
            lunarBase = null;
            coronaCenter = min.offset((rotated ? data.kind.sizeZ : data.kind.sizeX) / 2, CoronaGenerator.CENTER_Y,
                  (rotated ? data.kind.sizeX : data.kind.sizeZ) / 2);
            interior = CoronaGenerator.fieldBounds(coronaCenter, rotated);
        } else if (data.kind == MegastructureKind.CONDENSER && data.getBounds().height() == LunarArray.HEIGHT) {
            coronaCenter = null;
            sourceArray = data;
            lunarBase = min.offset(LunarArray.RADIUS, 0, LunarArray.RADIUS);
            interior = LunarArray.fieldBounds(lunarBase);
        } else {
            lunarBase = null;
            coronaCenter = null;
            BlockPos max = data.getMaxPos();
            // The inclusive maximum block belongs to the shell. Its near face is the interior limit.
            interior = new AABB(min.getX() + 1, min.getY() + 1, min.getZ() + 1, max.getX(), max.getY(), max.getZ());
        }
    }

    // Formed processing chambers. The rotor inventory occupies only its floor; its bore sits four blocks above it.
    IndustrialFieldHazard(ProcessingCache.Family family, BlockPos min, BlockPos max, boolean alongX) {
        lunarBase = coronaCenter = null;
        rotated = alongX;
        if (family == ProcessingCache.Family.TOWER) {
            // Only the central shaft is open, including the hole below the cap.
            channels = null;
            interior = new AABB(min.getX()+3, min.getY()+1, min.getZ()+3, min.getX()+4, max.getY()+1, min.getZ()+4);
        } else {
            boolean rotor = family == ProcessingCache.Family.ROTOR;
            int bottom = min.getY() + (rotor ? 2 : 1);
            int top = rotor ? bottom + 5 : max.getY();
            interior = new AABB(min.getX()+1, bottom, min.getZ()+1, max.getX(), top, max.getZ());
            // One broad query, followed by exact open rows of the rotor or gaps between electrodes.
            channels = new AABB[rotor ? 5 : 3];
            for (int i = 0; i < channels.length; i++) {
                int offset = rotor ? Math.abs(i - 2) : 2 * i;
                int start = 1 + offset, end = rotor ? 6 - offset : start + 1;
                int y = rotor ? bottom + i : bottom;
                int ceiling = rotor ? y + 1 : top;
                channels[i] = alongX
                      ? new AABB(min.getX()+1, y, min.getZ()+start, max.getX(), ceiling, min.getZ()+end)
                      : new AABB(min.getX()+start, y, min.getZ()+1, min.getX()+end, ceiling, max.getZ());
            }
        }
    }

    void tick(ServerLevel level, long synthesisJoules) {
        long now = level.getGameTime();
        if (now < nextPulse) return;
        if (nextPulse == Long.MIN_VALUE) ACTIVE.put(this, level.dimension());
        nextPulse = now + PERIOD;
        var contacts = level.getEntities((Entity) null, interior, this::exposed);
        if (contacts.isEmpty()) return;
        var source = lunarBase == null ? level.damageSources().source(DAMAGE) : null;
        float damage = synthesisJoules > 0 ? synthesisJoules / 1_000F : PLASMA_DAMAGE;
        IntOpenHashSet struck = null;
        for (Entity contact : contacts) {
            // NeoForge also returns physical parts. Route damage through one touched part per parent.
            if (contact instanceof PartEntity<?> part) {
                if (struck == null) struck = new IntOpenHashSet();
                if (!struck.add(part.getParent().getId())) continue;
            }
            Entity root = contact instanceof PartEntity<?> part ? part.getParent() : contact;
            if (lunarBase != null) {
                // exposed() already checked the parent. Do not send a second lethal hit after a verdict.
                if (root instanceof net.minecraft.server.level.ServerPlayer player
                      && dev.likeazusa2.mekanismarmory.common.horizon.HorizonTransit.inPassage(player, sourceArray)) continue;
                QuantumExecutionDeathLogic.executeLunarField(level, (LivingEntity) root);
            } else if (contact.hurt(source, damage) && coronaCenter != null) {
                if (!root.fireImmune()) root.igniteForSeconds(BURN_SECONDS);
            }
        }
    }

    private boolean exposed(Entity contact) {
        Entity root = contact instanceof PartEntity<?> part ? part.getParent() : contact;
        if (!(root instanceof LivingEntity living) || !living.isAlive() || living.isSpectator()
              || living instanceof ArmorStand || living instanceof Player player && player.isCreative()
              || contact == root && root.isMultipartEntity()) return false;
        return touches(contact.getBoundingBox());
    }

    private boolean touches(AABB box) {
        if (channels != null) {
            for (AABB channel : channels) if (channel.intersects(box)) return true;
            return false;
        }
        if (coronaCenter != null) return CoronaGenerator.touchesField(coronaCenter, rotated, box);
        return lunarBase == null || LunarArray.touchesField(lunarBase, box);
    }
}
