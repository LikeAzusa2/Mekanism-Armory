package dev.likeazusa2.mekanismarmory.common.combat;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.GravitationalConfinementUnit;
import dev.likeazusa2.mekanismarmory.common.module.GravitationalConfinementUnit.Range;
import dev.likeazusa2.mekanismarmory.common.omega.ability.InertialLockAbility;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import io.netty.buffer.ByteBuf;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import mekanism.api.gear.IModule;
import mekanism.api.gear.config.ModuleEnumConfig;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Combat integration for the Gravitational Confinement Unit.
 *
 * <p>The unit pulls every living target recently struck by one exact Atomic Edge towards the wielder and blocks the supported
 * teleports of only those targets that were paid for in the current server tick.
 *
 * <h2>Engagement identity and lifetime</h2>
 * {@link #onMeleeHit(Player, LivingEntity, ItemStack)} is the single registration entry point used by the shared advanced
 * combat dispatcher. A record is bound to the attacker UUID, the exact weapon stack object and the dimension of the hit, so a
 * sword handed from one player to another never carries the first player's engagements. The record stores only the target UUID
 * and dimension; the weak weapon key keeps a dropped stack from being retained. A record expires when the server tick elapsed
 * since its last hit is at least {@value #ENGAGEMENT_LIFETIME}, and a negative elapsed value is treated as invalid. Death,
 * leaving the level, server stop and a server switch remove the affected records.
 *
 * <h2>Per tick settlement and payment licence</h2>
 * {@link ServerTickEvent.Pre} pays once per still engaged target. The payment identity is the local server's
 * {@link MinecraftServer#getTickCount()}, not a world game time: {@code ServerTickEvent.Pre} runs before the world tick and the
 * world time has therefore not advanced for this server tick yet. A second Pre event for the same tick is ignored, so a target
 * can never be charged twice in one real tick. Each payment stores a licence containing the server, holder, exact weapon
 * identity, target, dimension, installed count, range, price, acceleration and lock state. Licences of different holders are
 * kept independently for the same target and are never overwritten by a later payment.
 *
 * <p>The licence is revalidated at the teleport event itself. A licence is valid only if its server and tick are still current,
 * the holder is still alive in this level with this exact stack in the main hand, the unit is still enabled, its current count,
 * range, price, acceleration and lock state match the snapshot, the target is still engaged, hostile, alive and in range.
 * The energy container is deliberately not required to still hold the price: an exact payment that empties the container
 * still completes its tick, and the next tick without a successful payment ends the licence.
 *
 * <p>The supported paths are the cancellable {@link EntityTeleportEvent} family (ender entity, ender pearl, chorus fruit,
 * teleport and spread-players commands) and Armory's own Vector Fold. Direct position writes by other mods are not intercepted.
 */
@EventBusSubscriber(modid = MekanismArmory.MOD_ID)
public final class GravitationalConfinementCombat {

    /**
     * How long one recorded engagement stays usable, in ticks from its last recorded hit.
     */
    public static final int ENGAGEMENT_LIFETIME = 200;

    /**
     * Largest selectable radius in blocks. It also bounds distance checks independent of a stale config.
     */
    public static final double MAXIMUM_DISTANCE = 12.0D;

    /**
     * Squared distance below which a target is already on top of the wielder and receives no normalized pull vector.
     */
    private static final double MINIMUM_PULL_DISTANCE_SQUARED = 1.0E-4D;

    /**
     * Engagement records keyed weakly by the weapon stack. A record contains no strong reference to a weapon or an entity.
     */
    private static final Map<ItemStack, WeaponRecord> WEAPONS = new WeakHashMap<>();

    /**
     * All licences paid in the current server tick, per target. A list is required because two holders may legitimately pay
     * for the same target; replacing the first licence with the second would drop a still valid confinement.
     */
    private static final Map<UUID, List<Licence>> LICENCES = new HashMap<>();

    /**
     * The tick whose licences are currently valid, or {@code -1} before the first settlement.
     */
    private static long currentTick = -1L;

    /**
     * The last tick settled on {@link #lastServer}. Used to reject a duplicated Pre event for the same real server tick.
     */
    private static long lastSettledTick = Long.MIN_VALUE;

    /**
     * The server of the last settlement. A different server invalidates every transient record.
     */
    private static MinecraftServer lastServer;

    private GravitationalConfinementCombat() {
    }

    // -------------------------------------------------------------------------------------------------------------
    // Native module tweaker registration helpers. The shared ArmoryModules registration needs exactly these three.
    // -------------------------------------------------------------------------------------------------------------

    /**
     * {@return the installed-count confinement radius config of an installed count}.
     *
     * <p>The default selection is the largest radius that count may select: eight for one unit, twelve for two. One unit
     * offers two choices (four/eight), two units offer three (four/eight/twelve).
     *
     * @param installedCount number of installed units
     */
    public static ModuleEnumConfig<Range> rangeConfig(int installedCount) {
        int count = Math.max(1, Math.min(GravitationalConfinementUnit.MAX_STACK_SIZE, installedCount));
        return ModuleEnumConfig.createBounded(GravitationalConfinementUnit.CONFINEMENT_RANGE,
              GravitationalConfinementUnit.defaultRange(count), GravitationalConfinementUnit.selectableRangeCount(count));
    }

    /**
     * {@return the saved-data codec of {@link #rangeConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static Codec<ModuleEnumConfig<Range>> rangeConfigCodec(int installedCount) {
        int count = Math.max(1, Math.min(GravitationalConfinementUnit.MAX_STACK_SIZE, installedCount));
        return ModuleEnumConfig.codec(Range.CODEC, Range.class, GravitationalConfinementUnit.selectableRangeCount(count));
    }

    /**
     * {@return the network codec of {@link #rangeConfig(int)} for an installed count}.
     *
     * @param installedCount number of installed units
     */
    public static StreamCodec<ByteBuf, ModuleEnumConfig<Range>> rangeConfigStreamCodec(int installedCount) {
        int count = Math.max(1, Math.min(GravitationalConfinementUnit.MAX_STACK_SIZE, installedCount));
        return ModuleEnumConfig.streamCodec(Range.STREAM_CODEC, Range.class, GravitationalConfinementUnit.selectableRangeCount(count));
    }

    // -------------------------------------------------------------------------------------------------------------
    // Attack registration
    // -------------------------------------------------------------------------------------------------------------

    /**
     * Records one effective main hand direct primary hit as the current engagement of this attacker, weapon and target.
     *
     * <p>A disabled unit, a configuration with no active mechanism, an ineligible entity or a non-hostile target records
     * nothing. The record binds the attacker and dimension, so a weapon handed to another player starts without the previous
     * player's targets.
     *
     * @param attacker attacking player
     * @param target   living target of the direct hit
     * @param weapon   main hand weapon used for the hit
     */
    public static void onMeleeHit(Player attacker, LivingEntity target, ItemStack weapon) {
        if (attacker.level().isClientSide() || !(attacker.level() instanceof ServerLevel level)) {
            return;
        }
        if (!isEligible(attacker) || !isEligible(target) || target == attacker) {
            return;
        }
        if (!(weapon.getItem() instanceof AtomicEdgeItem edge)) {
            return;
        }
        IModule<GravitationalConfinementUnit> module = edge.getEnabledModule(weapon, ArmoryModules.GRAVITATIONAL_CONFINEMENT_UNIT);
        if (module == null) {
            return;
        }
        GravitationalConfinementUnit custom = module.getCustomInstance();
        if (custom == null) {
            return;
        }
        int count = clampCount(module.getInstalledCount());
        //Both independent mechanisms are honoured: a zero pull with the teleport lock enabled is a valid paid engagement,
        //while both disabled is no effect at all.
        if (count == 0 || !custom.hasConfiguredEffect(count)) {
            return;
        }
        if (!isHostile(attacker, target)) {
            return;
        }
        if (attacker.getMainHandItem() != weapon) {
            return;
        }
        ResourceLocation dimension = level.dimension().location();
        long now = settlementTick(level.getServer());
        WeaponRecord record = WEAPONS.computeIfAbsent(weapon, WeaponRecord::new);
        if (!attacker.getUUID().equals(record.attacker) || !dimension.equals(record.dimension)) {
            //The same stack object changed hands or dimension: no target of the previous holder may follow it
            record.rebind(attacker.getUUID(), dimension);
        }
        record.engage(target.getUUID(), now);
    }

    // -------------------------------------------------------------------------------------------------------------
    // Per tick settlement
    // -------------------------------------------------------------------------------------------------------------

    /**
     * {@return the server tick identity used by engagement and payment lifetimes}.
     *
     * @param server running server
     */
    public static long settlementTick(MinecraftServer server) {
        return server.getTickCount();
    }

    /**
     * Settles every engaged target of every weapon once per real server tick.
     *
     * @param event native server tick event
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Pre event) {
        MinecraftServer server = event.getServer();
        if (lastServer != server) {
            WEAPONS.clear();
            LICENCES.clear();
            currentTick = -1L;
            lastSettledTick = Long.MIN_VALUE;
            lastServer = server;
        }
        long now = settlementTick(server);
        if (lastSettledTick == now) {
            //A duplicate Pre for one real tick must not charge or pull a target twice
            return;
        }
        lastSettledTick = now;
        //Prices never carry over into another tick: no payment in this tick, no lock in this tick
        LICENCES.clear();
        currentTick = now;
        if (WEAPONS.isEmpty()) {
            return;
        }
        int particles = 0;
        for (Iterator<Map.Entry<ItemStack, WeaponRecord>> weaponIterator = WEAPONS.entrySet().iterator(); weaponIterator.hasNext(); ) {
            Map.Entry<ItemStack, WeaponRecord> weaponEntry = weaponIterator.next();
            ItemStack weapon = weaponEntry.getKey();
            WeaponRecord record = weaponEntry.getValue();
            if (record.isEmpty()) {
                weaponIterator.remove();
                continue;
            }
            Wielder wielder = resolveWielder(server, weapon, record);
            if (wielder == null) {
                //A weapon outside the main hand of its recorded attacker confines nothing and is forgotten
                weaponIterator.remove();
                continue;
            }
            particles = settle(wielder, weapon, record, now, particles);
            if (record.isEmpty()) weaponIterator.remove();
        }
    }

    /**
     * Pays for and applies one tick of confinement to every still valid target of one weapon.
     *
     * @return the number of particle effects already sent in this tick
     */
    private static int settle(Wielder wielder, ItemStack weapon, WeaponRecord record, long now, int particles) {
        ServerPlayer holder = wielder.player;
        GravitationalConfinementUnit custom = wielder.custom;
        int count = wielder.count;
        long price = custom.getConfiguredEnergyPerTick(count);
        double acceleration = custom.getConfiguredAcceleration(count);
        boolean preventTeleport = custom.isPreventTeleport();
        int range = Math.min(custom.getConfiguredRange(count), (int) MAXIMUM_DISTANCE);
        if (price <= 0L || !custom.hasConfiguredEffect(count) || range <= 0) {
            record.targets.clear();
            return particles;
        }
        double rangeSquared = (double) range * range;
        //A fixed processing order makes the budget deterministic: the same targets always get the same payments
        for (UUID id : record.paymentOrder()) {
            Engagement engagement = record.targets.get(id);
            if (engagement == null || engagement.isExpired(now)) {
                record.remove(id);
                continue;
            }
            LivingEntity target = resolveTarget(wielder.level, engagement, id);
            if (target == null || target == holder || !isEligible(target)) {
                record.remove(id);
                continue;
            }
            if (!holder.isAlive() || holder.isRemoved() || holder.level() != target.level()) {
                continue;
            }
            if (!isHostile(holder, target)) {
                record.remove(id);
                continue;
            }
            double distanceSquared = holder.distanceToSqr(target);
            if (distanceSquared > rangeSquared) {
                //Out of range: remembered, so walking back inside the radius resumes the pull without a new hit
                continue;
            }
            boolean canPull = acceleration > 0.0D && distanceSquared > MINIMUM_PULL_DISTANCE_SQUARED;
            // A pull-only target at the holder has no direction. Keep the engagement for later,
            // but don't consume its fee or the limited particle budget while nothing can happen.
            if (!canPull && !preventTeleport) continue;
            if (!AdvancedEnergy.tryPay(weapon, price)) {
                //This target gets neither pull nor lock; the next target still gets its independent chance
                continue;
            }
            LICENCES.computeIfAbsent(id, key -> new ArrayList<>(1)).add(new Licence(record.weapon, now,
                  holder.getUUID(), id, wielder.level.dimension().location(), count, range,
                  price, acceleration, preventTeleport, holder.level().getServer()));
            if (canPull) {
                pull(target, holder.position().subtract(target.position()), acceleration);
            }
            if (particles < 12) {
                particles++;
                showConfinement(target, holder);
            }
        }
        return particles;
    }

    /**
     * Applies the paid velocity change to the target itself. Passengers and vehicles are never pushed: they may be friendly,
     * unengaged or unpaid.
     */
    private static void pull(LivingEntity target, Vec3 towards, double acceleration) {
        Vec3 push = towards.normalize().scale(acceleration);
        //The Omega Inertial Lock hook is scoped to this exact identifiable pull. It either pays for and prevents this one
        //push or leaves the existing confinement behavior untouched; normal entity motion is never intercepted elsewhere.
        if (InertialLockAbility.blockPull(target, push)) {
            return;
        }
        target.push(push);
        //The native movement flag makes the client accept the velocity change without a custom packet
        target.hurtMarked = true;
    }

    private static void showConfinement(LivingEntity target, Player holder) {
        if (!(target.level() instanceof ServerLevel level)) {
            return;
        }
        Vec3 position = target.position().add(0.0D, target.getBbHeight() * 0.5D, 0.0D);
        level.sendParticles(ParticleTypes.END_ROD, position.x, position.y, position.z, 1, 0.15D, 0.15D, 0.15D, 0.0D);
        if (level.getGameTime() % 10L == 0L) {
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, holder.getX(), holder.getY() + 1.0D, holder.getZ(), 1,
                  0.3D, 0.3D, 0.3D, 0.0D);
        }
    }

    // -------------------------------------------------------------------------------------------------------------
    // Teleport lock
    // -------------------------------------------------------------------------------------------------------------

    /**
     * Cancels supported teleports of a target whose current-tick licence is still completely valid.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityTeleport(EntityTeleportEvent event) {
        if (event.isCanceled() || event.getEntity().level().isClientSide()) {
            return;
        }
        LivingEntity target = movingEntity(event);
        if (target != null && isConfinementLockActive(target)) {
            event.setCanceled(true);
        }
    }

    /**
     * {@return the living entity the given supported teleport moves, or {@code null} for any other teleport}.
     */
    private static LivingEntity movingEntity(EntityTeleportEvent event) {
        if (event instanceof EntityTeleportEvent.EnderEntity ender) {
            return ender.getEntityLiving();
        }
        if (event instanceof EntityTeleportEvent.ChorusFruit chorus) {
            return chorus.getEntityLiving();
        }
        if (event instanceof EntityTeleportEvent.EnderPearl pearl) {
            return pearl.getPlayer();
        }
        if (event instanceof EntityTeleportEvent.TeleportCommand || event instanceof EntityTeleportEvent.SpreadPlayersCommand) {
            return event.getEntity() instanceof LivingEntity living ? living : null;
        }
        return null;
    }

    /**
     * {@return whether the given target has at least one fully valid licence in the current server tick}.
     *
     * @param target teleporting entity
     */
    public static boolean isConfinementLockActive(LivingEntity target) {
        if (target == null || target.isRemoved() || !target.isAlive() || target.isDeadOrDying()) {
            return false;
        }
        if (!(target.level() instanceof ServerLevel level)) return false;
        List<Licence> licences = LICENCES.get(target.getUUID());
        if (licences == null || licences.isEmpty()) {
            return false;
        }
        MinecraftServer server = level.getServer();
        long now = settlementTick(server);
        for (Licence licence : licences) {
            if (isValidLicence(licence, target, level, server, now)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Re-reads every condition at the teleport moment instead of trusting that the payment alone is enough.
     */
    private static boolean isValidLicence(Licence licence, LivingEntity target, ServerLevel level, MinecraftServer server, long now) {
        if (licence.server != server || licence.tick != now || !licence.target.equals(target.getUUID())) {
            return false;
        }
        if (!licence.dimension.equals(level.dimension().location()) || !target.level().equals(level)) {
            return false;
        }
        ServerPlayer holder = server.getPlayerList().getPlayer(licence.holder);
        if (holder == null || holder.isRemoved() || !holder.isAlive() || holder.level() != level) {
            return false;
        }
        ItemStack weapon = licence.weapon.get();
        if (weapon == null || holder.getMainHandItem() != weapon || !(weapon.getItem() instanceof AtomicEdgeItem edge)) {
            return false;
        }
        IModule<GravitationalConfinementUnit> module = edge.getEnabledModule(weapon, ArmoryModules.GRAVITATIONAL_CONFINEMENT_UNIT);
        if (module == null) {
            return false;
        }
        int count = clampCount(module.getInstalledCount());
        if (count == 0 || count != licence.count) {
            return false;
        }
        GravitationalConfinementUnit custom = module.getCustomInstance();
        if (custom == null) {
            return false;
        }
        //The enable, count and every tuning value are re-read at the teleport moment and compared with the paid licence, so
        //any edit after the payment invalidates the licence immediately. Switching the lock off after the payment therefore
        //invalidates the licence, and switching it on after a lock-free payment cannot grant a free lock for this tick.
        if (custom.isPreventTeleport() != licence.preventTeleport || !licence.preventTeleport) {
            return false;
        }
        if (custom.getConfiguredRange(count) != licence.range) {
            return false;
        }
        if (custom.getConfiguredEnergyPerTick(count) != licence.price || Double.compare(custom.getConfiguredAcceleration(count),
              licence.acceleration) != 0) {
            return false;
        }
        if (licence.range <= 0 || licence.range > MAXIMUM_DISTANCE) {
            return false;
        }
        Engagement engagement = engagementOf(weapon, target, now);
        if (engagement == null || !engagement.dimension().equals(level.dimension().location())) {
            return false;
        }
        if (!isHostile(holder, target)) {
            return false;
        }
        return !(holder.distanceToSqr(target) > (double) licence.range * licence.range);
    }

    /**
     * {@return the still valid engagement of this weapon with this target, or {@code null}}.
     */
    private static Engagement engagementOf(ItemStack weapon, LivingEntity target, long now) {
        WeaponRecord record = WEAPONS.get(weapon);
        if (record == null) {
            return null;
        }
        Engagement engagement = record.targets.get(target.getUUID());
        if (engagement == null || engagement.isExpired(now)) {
            return null;
        }
        return engagement;
    }

    // -------------------------------------------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------------------------------------------

    /**
     * Drops every engagement of a target that dies. A cancelled death is not a death, so a totem keeps the confinement.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity().level().isClientSide() || event.isCanceled()) {
            return;
        }
        forget(event.getEntity().getUUID());
    }

    /**
     * Drops every engagement of an entity that leaves the world, so a dimension change or unload cannot leave a stale record.
     */
    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof LivingEntity)) {
            return;
        }
        forget(event.getEntity().getUUID());
    }

    /**
     * Drops every record when the server stops. Nothing here is persisted, so nothing survives into the next session.
     */
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        WEAPONS.clear();
        LICENCES.clear();
        currentTick = -1L;
        lastSettledTick = Long.MIN_VALUE;
        lastServer = null;
    }

    private static void forget(UUID id) {
        LICENCES.remove(id);
        if (WEAPONS.isEmpty()) {
            return;
        }
        for (Iterator<Map.Entry<ItemStack, WeaponRecord>> iterator = WEAPONS.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<ItemStack, WeaponRecord> entry = iterator.next();
            entry.getValue().remove(id);
            if (entry.getValue().isEmpty()) {
                iterator.remove();
            }
        }
    }

    // -------------------------------------------------------------------------------------------------------------
    // Queries used by the server tick and by the game tests
    // -------------------------------------------------------------------------------------------------------------

    /**
     * {@return whether one weapon currently remembers the given target, regardless of range and payment}.
     */
    public static boolean isEngaged(ItemStack weapon, LivingEntity target, long now) {
        Engagement engagement = engagementOf(weapon, target, now);
        return engagement != null && engagement.dimension().equals(target.level().dimension().location());
    }

    /**
     * {@return the number of targets one weapon currently remembers}.
     */
    public static int engagedCount(ItemStack weapon) {
        WeaponRecord record = WEAPONS.get(weapon);
        return record == null ? 0 : record.targets.size();
    }

    /**
     * {@return whether the given target was paid for in the current tick and still satisfies every lock condition}.
     */
    public static boolean isPaidThisTick(LivingEntity target) {
        return isConfinementLockActive(target);
    }

    /**
     * {@return the still engaged target this weapon would settle in the current server tick, or {@code null}}.
     *
     * <p>This is the single settlement predicate of {@link #onServerTick(ServerTickEvent.Pre)}: a target is returned only when
     * its engagement is unexpired, its entity is still loaded, it is eligible and hostile to the holder, the holder is alive in
     * the same level and every config currently resolves to a positive price, a positive pull and a positive radius. Range is
     * not part of this query, because an out of range target stays remembered instead of being dropped.
     *
     * @param weapon Atomic Edge stack
     * @param target target to query
     *
     * @return the settled target, or {@code null} if this weapon would skip it this tick
     */
    public static LivingEntity settlementTarget(ItemStack weapon, LivingEntity target) {
        if (target == null) {
            return null;
        }
        MinecraftServer server = target.level().getServer();
        WeaponRecord record = server == null ? null : WEAPONS.get(weapon);
        if (server == null || record == null) {
            return null;
        }
        long now = settlementTick(server);
        Engagement engagement = engagementOf(weapon, target, now);
        if (engagement == null) {
            return null;
        }
        Wielder wielder = resolveWielder(server, weapon, record);
        if (wielder == null) {
            return null;
        }
        LivingEntity resolved = resolveTarget(wielder.level, engagement, target.getUUID());
        if (resolved != target || resolved == wielder.player || !isEligible(resolved)) {
            return null;
        }
        if (!wielder.player.isAlive() || wielder.player.isRemoved() || wielder.player.level() != resolved.level()) {
            return null;
        }
        if (!isHostile(wielder.player, resolved)) {
            return null;
        }
        long price = wielder.custom.getConfiguredEnergyPerTick(wielder.count);
        int range = Math.min(wielder.custom.getConfiguredRange(wielder.count), (int) MAXIMUM_DISTANCE);
        return price > 0L && wielder.custom.hasConfiguredEffect(wielder.count) && range > 0 ? resolved : null;
    }

    /**
     * {@return the server tick of the licences currently valid, or {@code -1}}.
     */
    public static long currentLicenceTick() {
        return currentTick;
    }

    /**
     * {@return the number of targets one weapon paid for in the current tick}.
     */
    public static int paidTargets(ItemStack weapon) {
        int paid = 0;
        for (List<Licence> licences : LICENCES.values()) {
            for (Licence licence : licences) {
                if (licence.weapon.get() == weapon) {
                    paid++;
                }
            }
        }
        return paid;
    }

    // -------------------------------------------------------------------------------------------------------------
    // Hostility and eligibility
    // -------------------------------------------------------------------------------------------------------------

    /**
     * {@return whether this target may be confined by this holder}.
     *
     * <p>Same-team players and creatures are excluded even when friendly fire is enabled. Player targets additionally follow
     * the server PvP switch. Owned entities (including horses, which are not {@code TamableAnimal}) are excluded when their
     * owner is the holder or an allied player. The PvP switch never filters ordinary creatures.
     */
    public static boolean isHostile(Player holder, LivingEntity target) {
        if (!isEligible(holder) || target == holder || !isEligible(target)) {
            return false;
        }
        if (target instanceof Player other) {
            return canOppose(holder, other);
        }
        if (isAllied(holder, target)) {
            return false;
        }
        return belongsNeitherTo(holder, target);
    }

    /**
     * {@return whether the target is not owned by the holder or by one of the holder's allies}.
     */
    private static boolean belongsNeitherTo(Player holder, LivingEntity target) {
        if (!(target instanceof OwnableEntity ownable)) {
            return true;
        }
        UUID owner = ownable.getOwnerUUID();
        if (owner == null) {
            return true;
        }
        if (owner.equals(holder.getUUID())) {
            return false;
        }
        MinecraftServer server = target.level().getServer();
        if (server == null) {
            return true;
        }
        Player ownerPlayer = server.getPlayerList().getPlayer(owner);
        if (ownerPlayer != null) {
            //An ally's pet is off limits even if friendly fire would allow hitting the ally itself
            return !isAllied(holder, ownerPlayer);
        }
        //An offline owner is not loaded, but the scoreboard can still prove an alliance by the owner's profile name
        if (server.getProfileCache() != null) {
            var profile = server.getProfileCache().get(owner);
            if (profile.isPresent()) {
                PlayerTeam ownerTeam = server.getScoreboard().getPlayersTeam(profile.get().getName());
                Team holderTeam = holder.getTeam();
                if (ownerTeam != null && holderTeam != null && holderTeam.isAlliedTo(ownerTeam)) {
                    return false;
                }
            }
        }
        //The profile cache is genuinely unavailable on the native game test server, so the scoreboard is also read by
        //the owner's real UUID string. Both teams must be present and the alliance is validated in both directions.
        Team holderTeam = holder.getTeam();
        if (holderTeam != null) {
            PlayerTeam ownerTeam = server.getScoreboard().getPlayersTeam(owner.toString());
            if (ownerTeam != null && (holderTeam.isAlliedTo(ownerTeam) || ownerTeam.isAlliedTo(holderTeam))) {
                return false;
            }
        }
        return true;
    }

    /**
     * {@return whether the scoreboard team relation of the holder forbids confining the target}.
     */
    public static boolean teamsAllow(Player holder, LivingEntity target) {
        return !isAllied(holder, target);
    }

    /**
     * {@return whether the holder may oppose the given player}.
     *
     * <p>The server must allow PvP, both players must be eligible and they must not share an allied team. Friendly fire on a
     * shared team does not make a teammate a valid confinement target.
     */
    public static boolean canOppose(Player holder, Player other) {
        if (holder == other || !isEligible(holder) || !isEligible(other) || isAllied(holder, other)) {
            return false;
        }
        MinecraftServer server = other.level().getServer();
        //Respect the native bilateral player permission gates as well as the server switch. The unconditional same-team
        //exclusion above is already applied, so this only tightens the filter and never bypasses it.
        return server != null && server.isPvpAllowed() && holder.canHarmPlayer(other) && other.canHarmPlayer(holder);
    }

    /**
     * {@return whether this entity may take part in a confinement at all}.
     */
    public static boolean isEligible(LivingEntity entity) {
        if (entity == null || entity.isRemoved() || !entity.isAlive() || entity.isDeadOrDying()) {
            return false;
        }
        if (entity instanceof Player player) {
            if (player.isSpectator() || player.getAbilities().invulnerable) {
                return false;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                GameType gameType = serverPlayer.gameMode.getGameModeForPlayer();
                return gameType != GameType.SPECTATOR && gameType != GameType.CREATIVE;
            }
        }
        return true;
    }

    private static boolean isAllied(Player holder, LivingEntity target) {
        Team holderTeam = holder.getTeam();
        return holderTeam != null && holderTeam.isAlliedTo(target.getTeam());
    }

    private static boolean isAllied(Player holder, Player other) {
        Team holderTeam = holder.getTeam();
        return holderTeam != null && holderTeam.isAlliedTo(other.getTeam());
    }

    // -------------------------------------------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------------------------------------------

    /**
     * Resolves the current main hand wielder recorded for this weapon. A weapon that changed hands, is not held in the main
     * hand, or is held by an ineligible player confines nothing for this tick.
     */
    private static Wielder resolveWielder(MinecraftServer server, ItemStack weapon, WeaponRecord record) {
        if (!(weapon.getItem() instanceof AtomicEdgeItem edge)) {
            return null;
        }
        ServerPlayer candidate = server.getPlayerList().getPlayer(record.attacker);
        if (candidate == null || candidate.getMainHandItem() != weapon) {
            return null;
        }
        if (!(candidate.level() instanceof ServerLevel level) || !level.dimension().location().equals(record.dimension)) {
            return null;
        }
        if (!isEligible(candidate)) {
            return null;
        }
        IModule<GravitationalConfinementUnit> module = edge.getEnabledModule(weapon, ArmoryModules.GRAVITATIONAL_CONFINEMENT_UNIT);
        if (module == null) {
            return null;
        }
        GravitationalConfinementUnit custom = module.getCustomInstance();
        if (custom == null) {
            return null;
        }
        int count = clampCount(module.getInstalledCount());
        if (count == 0 || !custom.hasConfiguredEffect(count)) {
            return null;
        }
        return new Wielder(candidate, level, custom, count);
    }

    /**
     * Resolves a remembered target by UUID in the remembered level, so no entity reference is ever stored.
     */
    private static LivingEntity resolveTarget(ServerLevel level, Engagement engagement, UUID id) {
        if (!level.dimension().location().equals(engagement.dimension())) {
            return null;
        }
        Entity entity = level.getEntity(id);
        return entity instanceof LivingEntity living ? living : null;
    }

    private static int clampCount(int installedCount) {
        return installedCount < 1 || installedCount > GravitationalConfinementUnit.MAX_STACK_SIZE ? 0 : installedCount;
    }

    /**
     * One weapon's engagement memory. Records never hold an entity, only its UUID and the dimension it was engaged in.
     */
    private static final class WeaponRecord {

        private final Map<UUID, Engagement> targets = new HashMap<>();
        private final WeakReference<ItemStack> weapon;
        private UUID[] order;
        private UUID attacker = new UUID(0L, 0L);
        private ResourceLocation dimension = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

        private WeaponRecord(ItemStack weapon) {
            this.weapon = new WeakReference<>(weapon);
        }

        private void rebind(UUID attacker, ResourceLocation dimension) {
            this.attacker = attacker;
            this.dimension = dimension;
            this.targets.clear();
            order = null;
        }

        private void engage(UUID id, long tick) {
            if (targets.put(id, new Engagement(dimension, tick)) == null) order = null;
        }

        private void remove(UUID id) {
            if (targets.remove(id) != null) order = null;
        }

        // A stable UUID order decides who gets the last Joules. Refreshes do not change it.
        private UUID[] paymentOrder() {
            if (order == null) {
                order = targets.keySet().toArray(UUID[]::new);
                Arrays.sort(order);
            }
            return order;
        }

        private boolean isEmpty() {
            return targets.isEmpty();
        }
    }

    private record Engagement(ResourceLocation dimension, long lastHitTick) {

        private boolean isExpired(long now) {
            long elapsed = now - lastHitTick;
            return elapsed < 0L || elapsed >= ENGAGEMENT_LIFETIME;
        }
    }

    private record Licence(WeakReference<ItemStack> weapon, long tick, UUID holder, UUID target, ResourceLocation dimension,
                           int count, int range, long price, double acceleration,
                           boolean preventTeleport, MinecraftServer server) {
    }

    private record Wielder(ServerPlayer player, ServerLevel level, GravitationalConfinementUnit custom, int count) {
    }
}
