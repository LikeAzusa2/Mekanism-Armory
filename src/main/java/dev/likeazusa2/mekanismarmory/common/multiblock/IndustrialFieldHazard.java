package dev.likeazusa2.mekanismarmory.common.multiblock;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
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
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.PartEntity;

/** One spatial query per operating structure per pulse. No per-block tickers or client damage. */
final class IndustrialFieldHazard {
    private static final ResourceKey<DamageType> DAMAGE = ResourceKey.create(Registries.DAMAGE_TYPE,
          MekanismArmory.id("industrial_field"));
    private static final int PERIOD = 2;
    private static final float AMOUNT = 20F;

    private final AABB interior;
    private final BlockPos lunarBase;
    private final BlockPos coronaCenter;
    private final boolean rotated;
    private long nextPulse = Long.MIN_VALUE;

    IndustrialFieldHazard(ArmoryMultiblockData data) {
        BlockPos min = data.getMinPos();
        rotated = data.rotated;
        if (data.kind == MegastructureKind.CORONA) {
            lunarBase = null;
            coronaCenter = min.offset((rotated ? data.kind.sizeZ : data.kind.sizeX) / 2, CoronaGenerator.CENTER_Y,
                  (rotated ? data.kind.sizeX : data.kind.sizeZ) / 2);
            interior = CoronaGenerator.fieldBounds(coronaCenter, rotated);
        } else if (data.kind == MegastructureKind.CONDENSER && data.getBounds().height() == LunarArray.HEIGHT) {
            coronaCenter = null;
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

    void tick(ServerLevel level) {
        long now = level.getGameTime();
        if (now < nextPulse) return;
        nextPulse = now + PERIOD;
        var contacts = level.getEntities((Entity) null, interior, this::exposed);
        if (contacts.isEmpty()) return;
        var source = level.damageSources().source(DAMAGE);
        IntOpenHashSet struck = null;
        for (Entity contact : contacts) {
            // NeoForge also returns physical parts. Route damage through one touched part per parent.
            if (contact instanceof PartEntity<?> part) {
                if (struck == null) struck = new IntOpenHashSet();
                if (!struck.add(part.getParent().getId())) continue;
            }
            contact.hurt(source, AMOUNT);
        }
    }

    private boolean exposed(Entity contact) {
        Entity root = contact instanceof PartEntity<?> part ? part.getParent() : contact;
        if (!(root instanceof LivingEntity living) || !living.isAlive() || living.isSpectator()
              || living instanceof ArmorStand || living instanceof Player player && player.isCreative()
              || contact == root && root.isMultipartEntity()) return false;
        if (coronaCenter != null) return CoronaGenerator.touchesField(coronaCenter, rotated, contact.getBoundingBox());
        return lunarBase == null || LunarArray.touchesField(lunarBase, contact.getBoundingBox());
    }
}
