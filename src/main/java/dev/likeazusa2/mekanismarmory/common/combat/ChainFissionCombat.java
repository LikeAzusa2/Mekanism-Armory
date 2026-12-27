package dev.likeazusa2.mekanismarmory.common.combat;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.item.AtomicEdgeItem;
import dev.likeazusa2.mekanismarmory.common.module.ChainFissionUnit;
import dev.likeazusa2.mekanismarmory.common.registry.ArmoryModules;
import dev.likeazusa2.mekanismarmory.common.registry.ArmorySounds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.energy.IEnergyContainer;
import mekanism.api.gear.IModule;
import mekanism.common.util.StorageUtils;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Team;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Combat integration for the Chain Fission Unit.
 *
 * <p>The unit counts fully charged, damage-applying primary melee hits per (attacker, weapon stack object, target,
 * dimension) tuple. When the installed tier's required hit count is reached (four, three or one), it detonates one spherical
 * fission shock centred on the struck target: every legal living victim of an enabled target category inside the tier radius
 * loses a fraction of <em>its own</em> shared combat baseline maximum health (see
 * {@link CombatTargetState#initialMaxHealth(LivingEntity)}), and the whole price of the blast is paid once.
 *
 * <p>The three native target filters of the unit select the <em>recipients of the blast only</em>. They never select who may
 * originate or advance a streak: an ordinary primary melee hit of an excluded category - a cow with hostile-only filters - is
 * still a fully qualified hit, it still counts, and its blast simply has no cow victim and damages only the enabled nearby
 * entities. The category of a candidate is exactly the Quantum Judgment classification
 * ({@link QuantumJudgmentCombat#classify(LivingEntity)} over the {@link QuantumJudgmentCombat.TargetCategory switch}), so
 * players and neutral mobs are neutral first, enemies and monsters are hostile, and everything else is friendly. An excluded
 * category is removed before its baseline is read, so it neither receives blast damage nor contributes to the planned damage
 * that the price is derived from; with every category switched off the unit has no recipient at all and does not advance a
 * streak, detonate or charge. The native legality rules below (attacker, own/allied pets, teammates, creative, spectator and
 * PvP) are hard requirements that enabling a category never widens.
 *
 * <h2>Single entry point</h2>
 * {@link #onMeleeHit(Player, LivingEntity, ItemStack)} is the only way this class can be reached. The shared advanced combat
 * dispatcher calls it once per accepted primary hit, after the legacy units settled, so this class registers no attack or
 * damage listener of its own: a sweep victim, a projectile, an offhand hit, a mob attack and the unit's own follow-up damage
 * can never advance a counter or start a second blast.
 *
 * <h2>Counters</h2>
 * Counters are isolated by attacker UUID, by weapon stack <em>object identity</em>, by target UUID and by dimension, so two
 * players, two swords of the same item, two victims and a target that moved to another dimension never share a streak. A streak
 * that sees no counted hit for {@link ChainFissionUnit#DURATION_TICKS} ticks - the boundary is inclusive, so exactly
 * {@value ChainFissionUnit#DURATION_TICKS} ticks without a hit already ends it - restarts from one. A disabled unit, a 0%
 * blast damage selection, a unit with every target category switched off and an unaffordable or fully refunded detonation
 * never advance the streak, and a detonation that could not happen keeps the streak saturated so the next valid hit retries
 * it. The counter map is weakly keyed by the weapon stack and stores only UUIDs, numbers and a dimension key, so no stale
 * entity or weapon is kept alive.
 *
 * <h2>Payment and effect</h2>
 * The complete plan (candidate list and unscaled damage sum) is computed before any energy is touched, from the enabled
 * target categories only. The full price is then
 * prepaid with {@link AdvancedEnergy#tryPay(ItemStack, long)}: prepaying keeps a damage event re-entered by the blast from
 * spending energy that was already budgeted for this blast, and the attack amplification reservation of the same attack stays
 * untouched. Each victim is then struck through {@link AdvancedCombatEvents#hurtSecondary(LivingEntity, DamageSource, float)},
 * which keeps the native armour, resistance, protection, shield, absorption, totem, cancellation and death handling in place and
 * blocks recursion into the seven new units. The damage type
 * {@code mekanismarmory:chain_fission} is only listed in {@code minecraft:bypasses_cooldown} by the centralized data
 * integrator, so a target that was just struck by the primary hit still takes the full blast; the unit never clears or sets
 * invulnerability frames itself.
 *
 * <p>After the strikes the real native result reported by {@link AdvancedCombatEvents#hurtSecondary} is collected for every
 * victim. That value is the {@code LivingDamageEvent.Post} of exactly that hit, which is fired after health and absorption are
 * really consumed and before a totem restores the victim, so a lethal hit saved by a consumed totem counts as a real hit even
 * though its health and absorption increase afterwards, while a cancelled, fully blocked or zeroed hit never does. If at least
 * one victim was really hit the prepaid price is kept, the streak is cleared and a native explosion particle effect is emitted
 * at the centre. If every strike was cancelled, fully blocked or otherwise had no effect, the full prepaid amount is returned
 * through the native {@link IEnergyContainer} and no effect is emitted, while the streak stays saturated for the next valid
 * hit. The unit never damages first and then ignores a failed payment.
 *
 * <p>Immediately before each strike the candidate is re-validated against the <em>current</em> exact stack module and its
 * current filters, not against the instance the plan was built from. A native config change replaces the custom instance, so a
 * filter that a damage handler of an earlier victim switched off excludes the later victims instead of leaving a stale
 * category in the plan; the already prepaid price of that detonation is not renegotiated, a skipped candidate is simply not
 * struck. The plan itself never consults a stale instance either, because it is built from one module snapshot per
 * detonation.
 */
public final class ChainFissionCombat {

    private static final Logger LOGGER = LoggerFactory.getLogger("MekanismArmory/ChainFission");

    /**
     * Damage type of the fission blast. The data file is owned by this module; only the shared cooldown tag entry is added by
     * the centralized integrator, which keeps armour, resistance, protection, shields, absorption, totems and cancellation
     * native.
     */
    public static final ResourceKey<DamageType> FISSION_DAMAGE_TYPE =
          ResourceKey.create(Registries.DAMAGE_TYPE, MekanismArmory.id("chain_fission"));

    /**
     * Hit streaks keyed weakly by the weapon stack object. One value holds the streaks of every attacker and victim that exact
     * stack ever hit, keyed by UUID and dimension only, so the map never keeps an entity or a copied stack alive.
     */
    private static final Map<ItemStack, Map<StreakKey, Streak>> STREAKS = new WeakHashMap<>();

    private ChainFissionCombat() {
    }

    /**
     * Counts one fully charged primary melee hit and detonates the blast once the tier's required hit count is reached.
     *
     * <p>Called by the shared advanced combat dispatcher for an accepted main hand primary hit whose native damage sequence
     * already applied damage or consumed absorption. This class registers no listener of its own, so the counter cannot be
     * advanced twice by one attack and the follow-up blast cannot recurse into the unit.
     *
     * @param attacker player whose main-hand Atomic Edge caused the hit
     * @param target   living target of the primary hit and centre of the blast
     * @param weapon   exact main-hand stack of the attack
     */
    public static void onMeleeHit(Player attacker, LivingEntity target, ItemStack weapon) {
        if (attacker == null || target == null || weapon == null) {
            return;
        }
        if (attacker.level().isClientSide() || !(attacker.level() instanceof ServerLevel level)) {
            return;
        }
        if (target.level() != level) {
            return;
        }
        if (!(weapon.getItem() instanceof AtomicEdgeItem edge)) {
            return;
        }
        if (!attacker.isAlive() || attacker.isDeadOrDying()) {
            return;
        }
        if (target.isRemoved() || !target.isAlive() || target.isDeadOrDying()) {
            return;
        }
        //Enabled module only: a disabled unit is behaviourally identical to a stack without it, neither advancing nor paying
        IModule<ChainFissionUnit> module = edge.getEnabledModule(weapon, ArmoryModules.CHAIN_FISSION_UNIT);
        if (module == null) {
            return;
        }
        //Native Mekanism rebuilds the custom instance when replaceModuleConfig changes a config list, and the instance binds
        //the configured damage selection immutably. Reading it from this attack's installed module applies a tweaker change
        //to this very hit without a static cache, while stacks with different configs stay independent.
        ChainFissionUnit custom = module.getCustomInstance();
        if (custom == null) {
            return;
        }
        int installedCount = Math.max(1, Math.min(ChainFissionUnit.MAX_STACK_SIZE, module.getInstalledCount()));
        int hitsRequired = custom.getConfiguredHitsRequired(installedCount);
        double radius = custom.getConfiguredRadius(installedCount);
        //A zero blast damage selection has no sub-effect at all: it neither advances the streak nor detonates nor charges
        double damageFraction = custom.getConfiguredDamageFraction(installedCount);
        if (hitsRequired <= 0 || !(radius > 0.0D) || !(damageFraction > 0.0D)) {
            return;
        }
        //Every target category switched off leaves the blast without any possible recipient, so the unit is equally inert:
        //no streak advance and no fee, whatever the ordinary melee hit struck
        if (!custom.hasAnyTargetCategory()) {
            return;
        }
        long now = level.getGameTime();
        Map<StreakKey, Streak> weaponStreaks = STREAKS.computeIfAbsent(weapon, stack -> new HashMap<>());
        weaponStreaks.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
        //The dimension is part of the identity of a streak, so a target that left this dimension can never inherit its old count
        StreakKey key = new StreakKey(attacker.getUUID(), target.getUUID(), level.dimension());
        Streak streak = weaponStreaks.get(key);
        if (streak == null || streak.isExpired(now)) {
            streak = new Streak(0, now);
            weaponStreaks.put(key, streak);
        }
        //Saturate at the required count: a detonation that could not happen must be retried by the next valid hit
        streak.hits = Math.min(hitsRequired, streak.hits + 1);
        streak.lastHitTick = now;
        if (streak.hits < hitsRequired) {
            return;
        }

        List<PlannedVictim> plan = plan(level, attacker, target, radius, installedCount, custom);
        if (plan.isEmpty()) {
            //Nothing legal in range: no target, no price and the saturated streak stays for the next hit
            return;
        }
        double radiusSquared = radius * radius;
        double totalRawDamage = 0.0D;
        double totalTierRawDamage = 0.0D;
        double totalDamage = 0.0D;
        for (PlannedVictim victim : plan) {
            totalRawDamage += victim.rawDamage();
            totalTierRawDamage += victim.tierRawDamage();
            totalDamage += victim.damage();
        }
        if (!(totalRawDamage > 0.0D) || !(totalTierRawDamage > 0.0D) || !(totalDamage > 0.0D)) {
            return;
        }
        long price = custom.getConfiguredEnergyCost(installedCount, totalRawDamage, totalTierRawDamage);
        if (price <= 0L) {
            return;
        }
        //Cheap read-only gate first so a saturated streak is kept without touching the energy container at all
        if (AdvancedEnergy.available(weapon) < price) {
            return;
        }
        DamageSource source = fissionSource(level, attacker);
        if (source == null) {
            //The damage type data file is missing: never invent another type, just keep the saturated streak
            return;
        }
        //Prepay the whole blast once, all or nothing. The damage sequence below can therefore re-enter damage events without
        //being able to steal the budget this blast already reserved, and the attack amplification cost of the same attack
        //stays reserved inside AdvancedEnergy.
        if (!AdvancedEnergy.tryPay(weapon, price)) {
            //Race with another spender: no blast, no charge and the saturated streak is kept for the next hit
            return;
        }
        boolean applied = false;
        for (PlannedVictim victim : plan) {
            LivingEntity entity = victim.entity();
            //Re-validate the candidate at the moment it is struck. A damage handler of an earlier victim of this same blast can
            //change teams, the PvP switch, the life state or the position of a later candidate, and a stale plan entry must
            //never hit it. The planned price was already paid once, so a skipped candidate is not refunded separately. The
            //category filter is read from the current exact stack module here as well, so a filter that was switched during
            //this very blast excludes the later victim instead of a stale snapshot of the plan.
            if (!stillValidVictim(level, attacker, target, entity, radiusSquared)) {
                continue;
            }
            ChainFissionUnit current = currentUnit(weapon);
            if (current == null || !targetsCategory(current, entity)) {
                continue;
            }
            //The real return value of hurtSecondary is the only success signal. It reports the LivingDamageEvent.Post of this
            //very hit, which fires after health and absorption were really consumed and before a totem restores the victim.
            //A hit that consumed a totem therefore counts as real even though the victim's health and absorption rise
            //afterwards, which a before/after health comparison would wrongly treat as no effect and refund. A cancelled, fully
            //blocked or zeroed hit reports false, so it never charges.
            if (AdvancedCombatEvents.hurtSecondary(entity, source, (float) victim.damage())) {
                applied = true;
            }
        }
        if (!applied) {
            //Every strike was cancelled or had no effect: return exactly what this detonation paid, keep the saturated streak
            //and emit nothing
            refund(weapon, price);
            return;
        }
        weaponStreaks.remove(key);
        if (weaponStreaks.isEmpty()) {
            STREAKS.remove(weapon);
        }
        spawnBlast(level, target, radius);
    }

    /**
     * Expires the streaks of one weapon that are only still present because that weapon has not been used since.
     *
     * @param weapon weapon stack, matched by object identity
     * @param now    current game time
     */
    public static void expireStreaks(ItemStack weapon, long now) {
        if (weapon == null) {
            return;
        }
        Map<StreakKey, Streak> weaponStreaks = STREAKS.get(weapon);
        if (weaponStreaks == null) {
            return;
        }
        weaponStreaks.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
        if (weaponStreaks.isEmpty()) {
            STREAKS.remove(weapon);
        }
    }

    /**
     * Builds the deterministic, fully costed victim plan of one detonation.
     *
     * <p>Victims are gathered in a sphere around the struck target's centre, filtered exactly like a native area effect would
     * be, filtered again by the target category filters of this module instance - the struck centre included - and sorted by
     * UUID so the cost and the damage order never depend on iteration order. The category filter runs <em>before</em> the
     * victim's baseline is read, so an excluded entity never becomes a planned victim and never adds to the planned damage the
     * price is derived from. Each victim's raw damage uses that victim's own shared baseline maximum health.
     */
    private static List<PlannedVictim> plan(ServerLevel level, Player attacker, LivingEntity centre, double radius,
          int installedCount, ChainFissionUnit custom) {
        Vec3 origin = centre.getBoundingBox().getCenter();
        AABB search = new AABB(origin.x - radius, origin.y - radius, origin.z - radius,
              origin.x + radius, origin.y + radius, origin.z + radius);
        double radiusSquared = radius * radius;
        List<LivingEntity> candidates = new ArrayList<>();
        for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, search)) {
            if (!isLegalVictim(level, attacker, candidate)) {
                continue;
            }
            if (!targetsCategory(custom, candidate)) {
                continue;
            }
            if (candidate.getBoundingBox().getCenter().distanceToSqr(origin) > radiusSquared) {
                continue;
            }
            candidates.add(candidate);
        }
        candidates.sort(Comparator.comparing(LivingEntity::getUUID));
        List<PlannedVictim> plan = new ArrayList<>(candidates.size());
        for (LivingEntity candidate : candidates) {
            double baseline = CombatTargetState.initialMaxHealth(candidate);
            //The selected absolute damage fraction, already capped by the installed count, is the raw plan amount used for
            //the actual strike. The shared price normalization separately sums the default-tier raw damage and applies the
            //selected/tier ratio once, so the default reproduces the historical price exactly while a lower selection lowers
            //both damage and price proportionally.
            double rawDamage = custom.getConfiguredRawDamage(baseline, installedCount);
            double tierRawDamage = ChainFissionUnit.rawDamage(baseline, installedCount);
            if (!(rawDamage > 0.0D) || !(tierRawDamage > 0.0D)) {
                continue;
            }
            plan.add(new PlannedVictim(candidate, rawDamage, tierRawDamage,
                  custom.getConfiguredDamage(baseline, installedCount)));
        }
        return plan;
    }

    /**
     * {@return whether this entity may still be struck by the blast of this attacker right now}.
     *
     * <p>Used for every candidate immediately before its strike, so a damage handler that ran for an earlier victim cannot
     * leave a stale plan entry behind that is dead, unloaded, teleported out of the radius or no longer a legal victim.
     */
    private static boolean stillValidVictim(ServerLevel level, Player attacker, LivingEntity centre, LivingEntity candidate,
          double radiusSquared) {
        if (candidate.isRemoved() || !candidate.isAlive() || candidate.isDeadOrDying()) {
            return false;
        }
        if (candidate.level() != level) {
            return false;
        }
        if (!isLegalVictim(level, attacker, candidate)) {
            return false;
        }
        return candidate.getBoundingBox().getCenter().distanceToSqr(centre.getBoundingBox().getCenter()) <= radiusSquared;
    }

    /**
     * {@return the custom instance of the enabled unit on this exact stack right now, or {@code null} when it is disabled,
     * removed or not yet built}.
     *
     * <p>Native Mekanism builds a new custom instance whenever the config list of the module is replaced, and every config edit
     * goes through that replacement. Reading it again therefore observes a filter that was toggled during this very blast,
     * while a stack without the unit and a disabled unit stay inert.
     *
     * @param weapon exact main-hand stack of the attack
     */
    @Nullable
    private static ChainFissionUnit currentUnit(ItemStack weapon) {
        if (weapon == null || weapon.isEmpty() || !(weapon.getItem() instanceof AtomicEdgeItem edge)) {
            return null;
        }
        IModule<ChainFissionUnit> module = edge.getEnabledModule(weapon, ArmoryModules.CHAIN_FISSION_UNIT);
        return module == null ? null : module.getCustomInstance();
    }

    /**
     * {@return whether the configured filters of this unit include the category of this entity}.
     *
     * <p>The category is the shared Quantum Judgment classification, so this unit never invents a divergent notion of
     * hostile, neutral and friendly: a player or a neutral mob is neutral first, an enemy or monster is hostile, and
     * everything else is friendly.
     *
     * @param custom   configured unit instance of the exact stack
     * @param entity   potential fission victim
     */
    private static boolean targetsCategory(ChainFissionUnit custom, LivingEntity entity) {
        return switch (QuantumJudgmentCombat.classify(entity)) {
            case HOSTILE -> custom.targetsHostile();
            case NEUTRAL -> custom.targetsNeutral();
            case FRIENDLY -> custom.targetsFriendly();
        };
    }

    /**
     * {@return whether this entity may be damaged by the blast of this attacker}.
     *
     * <p>The attacker itself, dying or removed entities, spectators and creative players are always excluded. An entity owned by
     * the attacker or by an <em>allied</em> player - online or, when the cached profile still proves the team, offline - is
     * excluded as well, which covers wolves, cats, parrots, horses and every other {@link OwnableEntity} instead of only tamed
     * animals. A shared scoreboard team always excludes a victim - even when
     * friendly fire is enabled, because an area effect of this unit is never allowed to hit a teammate. Players additionally
     * require the server to allow player versus player combat; creatures are never gated by that server switch, so disabling PvP
     * does not make ordinary mobs immune.
     */
    private static boolean isLegalVictim(ServerLevel level, Player attacker, LivingEntity candidate) {
        if (candidate == attacker || candidate.isRemoved() || !candidate.isAlive() || candidate.isDeadOrDying()) {
            return false;
        }
        if (ownedByAttackerOrAlly(level, attacker, candidate)) {
            return false;
        }
        if (candidate instanceof Player other) {
            return canOppose(level, attacker, other);
        }
        //Creatures follow the same unconditional team rule, without the player versus player server gate
        return !sharesTeam(attacker, candidate);
    }

    /**
     * {@return whether the victim is owned by the attacker or by a player on the attacker's team}.
     *
     * <p>The owner is resolved exactly like {@link OwnableEntity#getOwner()} does, so this matches the native notion of
     * ownership of a tamed animal or a horse. The decision is purely the team relation: friendly fire never makes the pet of a
     * teammate a legal target, and the server wide PvP switch is not consulted here.
     *
     * <p>The owner is looked up online first through the player list, the same authoritative lookup the companion
     * {@code GravitationalConfinementCombat} uses, so an owning player counts in every dimension and not only in the level of
     * the pet. Only when no online player holds that UUID is the cached profile name read from the scoreboard team, so a pet of
     * an offline ally whose profile is still cached is excluded as well. If the native profile cache is unavailable, the
     * owner's real UUID string is read from the same scoreboard with a bilateral alliance check. An owner that is offline,
     * uncached and not present on the scoreboard under either identity cannot be classified by team at all, and such a pet is
     * treated as unowned rather than silently guessed.
     */
    private static boolean ownedByAttackerOrAlly(ServerLevel level, Player attacker, LivingEntity candidate) {
        if (!(candidate instanceof OwnableEntity ownable)) {
            return false;
        }
        UUID owner = ownable.getOwnerUUID();
        if (owner == null) {
            return false;
        }
        if (owner.equals(attacker.getUUID())) {
            return true;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return false;
        }
        //Online owner: independent of dimension, because the player list is server wide
        Player ownerPlayer = server.getPlayerList().getPlayer(owner);
        if (ownerPlayer != null) {
            return ownerPlayer != attacker && sharesTeam(attacker, ownerPlayer);
        }
        //Keep the cached-profile name path, then fall back to the owner's real UUID string on the native scoreboard. The
        //native GameTestServer has no profile cache, so the UUID-string membership is the path that can be proven there.
        return sharesCachedProfileTeam(server, attacker, owner) || sharesOwnerUuidTeam(server, attacker, owner);
    }

    /**
     * {@return whether the scoreboard team of the owner's real UUID string proves a bilateral alliance with the attacker}.
     *
     * <p>The scoreboard stores team members by profile name, but a fully offline owner has no resolvable name on the native
     * game test server. The owner UUID string is still a real scoreboard member and is validated in both directions.
     */
    private static boolean sharesOwnerUuidTeam(MinecraftServer server, Player attacker, UUID owner) {
        Team ownTeam = attacker.getTeam();
        if (ownTeam == null) {
            return false;
        }
        Team ownerTeam = server.getScoreboard().getPlayersTeam(owner.toString());
        return ownerTeam != null && (ownTeam.isAlliedTo(ownerTeam) || ownerTeam.isAlliedTo(ownTeam));
    }

    /**
     * {@return whether the cached profile name of a not loaded owner proves an alliance on the scoreboard}.
     *
     * <p>The scoreboard stores team members by profile name, so the cached profile is the only way to resolve the team of an
     * owner who is offline. This is a pure cache read: it never triggers a name lookup over the network and never creates a
     * cache entry of its own.
     */
    private static boolean sharesCachedProfileTeam(MinecraftServer server, Player attacker, UUID owner) {
        Team ownTeam = attacker.getTeam();
        if (ownTeam == null || server.getProfileCache() == null) {
            return false;
        }
        return server.getProfileCache().get(owner).map(profile -> {
            Team ownerTeam = server.getScoreboard().getPlayersTeam(profile.getName());
            return ownerTeam != null && (ownTeam.isAlliedTo(ownerTeam) || ownerTeam.isAlliedTo(ownTeam));
        }).orElse(false);
    }

    /**
     * {@return whether both entities are on the same scoreboard team}.
     *
     * <p>This deliberately ignores {@link Team#isAllowFriendlyFire()}: the contract of this unit excludes every teammate of the
     * attacker unconditionally.
     */
    private static boolean sharesTeam(Player attacker, Entity other) {
        Team ownTeam = attacker.getTeam();
        if (ownTeam == null) {
            return false;
        }
        Team otherTeam = other.getTeam();
        if (otherTeam == null) {
            return false;
        }
        return ownTeam.isAlliedTo(otherTeam) || otherTeam.isAlliedTo(ownTeam);
    }

    /**
     * {@return whether the attacker may legally harm this player}.
     *
     * <p>Creative, spectator and invulnerable players are excluded, a shared team excludes the victim unconditionally - friendly
     * fire does not change that - and the server must allow player versus player combat.
     */
    private static boolean canOppose(ServerLevel level, Player attacker, Player other) {
        if (other == attacker || other.isRemoved() || !other.isAlive() || other.isDeadOrDying()) {
            return false;
        }
        if (other.isCreative() || other.isSpectator() || other.getAbilities().invulnerable) {
            return false;
        }
        if (sharesTeam(attacker, other)) {
            return false;
        }
        MinecraftServer server = level.getServer();
        if (server == null || !server.isPvpAllowed()) {
            return false;
        }
        return attacker.canHarmPlayer(other) && other.canHarmPlayer(attacker);
    }

    /**
     * {@return the damage source that attributes the blast directly and logically to the attacking player, or {@code null}
     * if the module's damage type data file is unavailable}.
     */
    private static DamageSource fissionSource(ServerLevel level, Player attacker) {
        Holder<DamageType> holder = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
              .getHolder(FISSION_DAMAGE_TYPE).orElse(null);
        if (holder == null) {
            LOGGER.warn("Chain fission damage type {} is unavailable; the detonation is skipped", FISSION_DAMAGE_TYPE.location());
            return null;
        }
        return new DamageSource(holder, attacker, attacker);
    }

    /**
     * Returns the exact amount this detonation prepaid through the native energy container.
     *
     * <p>This only gives back energy that was taken moments earlier by this detonation; it never creates energy. The container
     * is a component of the weapon stack and the weapon still holds the charge that was just extracted, so the insert fits.
     */
    private static void refund(ItemStack weapon, long amount) {
        if (amount <= 0L) {
            return;
        }
        IEnergyContainer energy = StorageUtils.getEnergyContainer(weapon, 0);
        if (energy == null) {
            LOGGER.warn("Chain fission could not refund {} J because the weapon has no energy container", amount);
            return;
        }
        energy.insert(amount, Action.EXECUTE, AutomationType.MANUAL);
    }

    /**
     * Emits the native blast effect at the centre. No explosion entity is created, so terrain is never touched.
     */
    private static void spawnBlast(ServerLevel level, LivingEntity centre, double radius) {
        Vec3 origin = centre.getBoundingBox().getCenter();
        ArmorySounds.at(level, origin, ArmorySounds.EDGE_FISSION, .76F);
        level.sendParticles(ParticleTypes.EXPLOSION, origin.x, origin.y, origin.z, 1, 0.0D, 0.0D, 0.0D, 0.0D);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, origin.x, origin.y, origin.z, 24,
              radius * 0.4D, 0.4D, radius * 0.4D, 0.05D);
    }

    /**
     * One legal victim of a detonation and its already computed damage.
     */
    private record PlannedVictim(LivingEntity entity, double rawDamage, double tierRawDamage, double damage) {
    }

    /**
     * Identity of one hit streak: the attacker, the victim and the dimension they hit in, deliberately without any entity or
     * weapon reference. The dimension is part of the identity so a fight that moved to another level starts a fresh streak.
     */
    private record StreakKey(UUID attacker, UUID target, ResourceKey<Level> dimension) {
    }

    /**
     * One hit streak. Everything here is memory only and expires {@link ChainFissionUnit#DURATION_TICKS} ticks after its most
     * recent counted hit.
     */
    private static final class Streak {

        private int hits;
        private long lastHitTick;

        private Streak(int hits, long lastHitTick) {
            this.hits = hits;
            this.lastHitTick = lastHitTick;
        }

        private boolean isExpired(long now) {
            return now - lastHitTick >= ChainFissionUnit.DURATION_TICKS;
        }
    }
}