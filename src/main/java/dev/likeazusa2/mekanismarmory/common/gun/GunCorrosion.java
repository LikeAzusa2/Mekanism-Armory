package dev.likeazusa2.mekanismarmory.common.gun;

import dev.likeazusa2.mekanismarmory.common.network.GunNetwork;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import java.lang.ref.WeakReference;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Paid acid attachment: independent burn and armor loss, strongest wins; refresh never delays the next burn. */
public final class GunCorrosion {
    public static final int DURATION_TICKS = 60;
    public static final int BURN_INTERVAL = 10;
    public static final ResourceLocation MODIFIER_ID = ResourceLocation.fromNamespaceAndPath("mekanismarmory", "acid_corrosion");
    private static final WeakHashMap<LivingEntity, Active> ACTIVE = new WeakHashMap<>();
    private GunCorrosion() {}

    public static boolean apply(@Nullable LivingEntity target, int armorPoints) {
        return apply(target, armorPoints, 0, null, target == null ? Vec3.ZERO : target.position());
    }

    /** Only after the contact's native hurt pipeline accepted it, including a genuine zero-damage hit. */
    public static boolean apply(@Nullable LivingEntity living, int armorPoints, int burnDps, @Nullable Entity owner, Vec3 origin) {
        return apply(living, armorPoints, burnDps, owner, origin, living);
    }

    public static boolean apply(@Nullable LivingEntity living, int armorPoints, int burnDps, @Nullable Entity owner,
          Vec3 origin, @Nullable Entity struck) {
        if (living == null || living.level().isClientSide() || !living.isAlive() || living.isRemoved()
              || living.isDeadOrDying() || living.isSpectator() || armorPoints < 0 || burnDps < 0
              || armorPoints == 0 && burnDps == 0) return false;
        if (living instanceof Player player && (player.isCreative() || player.getAbilities().invulnerable)) return false;
        AttributeInstance armor = armorOf(living);
        if (armor == null && burnDps == 0) return false;
        long now = gameTime(living.level());
        Active active = ACTIVE.get(living);
        if (active != null) {
            tick(living); //Settle due damage and each independent expiry before refreshing only a paid sub-effect.
            active = ACTIVE.get(living);
        }
        if (!living.isAlive()) return false;
        if (active == null) { active = new Active(now); ACTIVE.put(living, active); }
        if (armor != null && armorPoints > 0) {
            active.strength = Math.max(active.strength, armorPoints);
            active.armorExpiry = now + DURATION_TICKS;
        }
        if (burnDps > 0) {
            if (burnDps > active.burnDps) {
                if (active.burnDps == 0) active.nextBurn = now + BURN_INTERVAL;
                active.burnDps = burnDps;
                active.owner = owner;
                active.origin = origin;
                active.burnTarget = new WeakReference<>(struck == null ? living : struck);
            }
            active.burnExpiry = now + DURATION_TICKS;
        }
        write(living, active.strength);
        sync(living);
        return true;
    }

    public static int remainingTicks(@Nullable LivingEntity living) {
        if (living == null || living.level().isClientSide()) return 0;
        Active active = ACTIVE.get(living);
        return active == null ? 0 : (int) Math.max(0, Math.max(active.armorExpiry, active.burnExpiry) - gameTime(living.level()));
    }

    public static int armorReduction(@Nullable LivingEntity living) {
        Active active = living == null ? null : ACTIVE.get(living);
        return active == null || active.armorExpiry <= gameTime(living.level()) ? 0 : active.strength;
    }

    public static int burnDamagePerSecond(@Nullable LivingEntity living) {
        Active active = living == null ? null : ACTIVE.get(living);
        return active == null || active.burnExpiry <= gameTime(living.level()) ? 0 : active.burnDps;
    }

    public static void tick(@Nullable LivingEntity living) {
        if (living == null || living.level().isClientSide()) return;
        Active active = ACTIVE.get(living);
        if (active == null) return;
        if (!living.isAlive() || living.isRemoved() || living.isDeadOrDying()) { clear(living); return; }
        long now = gameTime(living.level());
        //Inclusive damage endpoint: an isolated attachment burns at +10,+20,...,+60, then expires.
        while (active.burnDps > 0 && active.nextBurn <= Math.min(now, active.burnExpiry)) {
            active.nextBurn += BURN_INTERVAL;
            var source = GunDamage.acidBurnSource(living.level(), active.owner, active.origin);
            Entity struck = active.burnTarget.get();
            if (struck == null || GunCollision.root(struck) != living) struck = living;
            if (source != null) GunDamage.hurt(struck, source, active.burnDps / 2.0F, 0);
            if (ACTIVE.get(living) != active || !living.isAlive()) return;
        }
        boolean changed = false;
        if (active.burnDps > 0 && now >= active.burnExpiry) {
            active.burnDps = 0; active.burnExpiry = 0; active.owner = null; active.burnTarget.clear(); changed = true;
        }
        if (active.strength > 0 && now >= active.armorExpiry) {
            active.strength = 0; active.armorExpiry = 0; changed = true;
        }
        if (active.strength == 0 && active.burnDps == 0) { clear(living); return; }
        write(living, active.strength);
        if (changed) sync(living);
    }

    public static void clear(@Nullable LivingEntity living) {
        if (living == null) return;
        Active removed = ACTIVE.remove(living);
        AttributeInstance armor = armorOf(living);
        if (armor != null) armor.removeModifier(MODIFIER_ID);
        if (removed != null && !living.level().isClientSide()) GunNetwork.sendCorrosion(living, 0, 0, 0);
    }

    public static void clearLevel(@Nullable LevelAccessor level) {
        for (LivingEntity living : new ArrayList<>(ACTIVE.keySet())) if (living.level() == level) clear(living);
    }

    public static void clearAll() {
        for (LivingEntity living : new ArrayList<>(ACTIVE.keySet())) clear(living);
    }

    public static List<LivingEntity> corroded(Level level) {
        List<LivingEntity> result = new ArrayList<>();
        for (LivingEntity living : new ArrayList<>(ACTIVE.keySet())) {
            if (living.level() == level && remainingTicks(living) > 0) result.add(living);
        }
        return result;
    }

    public static void refresh(@Nullable LivingEntity living) {
        Active active = living == null ? null : ACTIVE.get(living);
        if (active != null) write(living, active.strength);
    }

    public static void sync(LivingEntity living) {
        Active active = ACTIVE.get(living);
        if (active != null) GunNetwork.sendCorrosion(living, remainingTicks(living), Math.min(6, armorReduction(living)),
              Math.min(4, burnDamagePerSecond(living)));
    }

    private static void write(LivingEntity living, int strength) {
        AttributeInstance armor = armorOf(living);
        if (armor == null) return;
        AttributeModifier old = armor.getModifier(MODIFIER_ID);
        if (strength <= 0) { if (old != null) armor.removeModifier(MODIFIER_ID); return; }
        if (old != null && old.amount() == -strength && old.operation() == AttributeModifier.Operation.ADD_VALUE) return;
        armor.removeModifier(MODIFIER_ID);
        armor.addTransientModifier(new AttributeModifier(MODIFIER_ID, -strength, AttributeModifier.Operation.ADD_VALUE));
    }

    @Nullable private static AttributeInstance armorOf(LivingEntity living) { return living.getAttribute(Attributes.ARMOR); }
    private static long gameTime(Level level) {
        MinecraftServer server = level.getServer();
        return server == null ? level.getGameTime() : server.overworld().getGameTime();
    }
    private static final class Active {
        int strength;
        int burnDps;
        long armorExpiry;
        long burnExpiry;
        long nextBurn;
        @Nullable Entity owner;
        Vec3 origin = Vec3.ZERO;
        WeakReference<Entity> burnTarget = new WeakReference<>(null);
        Active(long now) { nextBurn = now + BURN_INTERVAL; }
    }
}
