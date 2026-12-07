package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.GunProjectile;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Entity type registry of the rifle projectiles.
 *
 * <p>The registry instance is a public constant: {@code MekanismArmory} attaches {@link #ENTITIES} to the mod event bus, and
 * every {@link DeferredHolder} of this class is only resolvable after that registration ran. The projectile type is created
 * with a fixed tiny box; the projectile itself never relies on that box for collisions, because every impact is decided by
 * its own swept segment ray. The box therefore only matters for the client side interpolation of the streamed projectile.
 */
public final class ArmoryGunEntities {

    private ArmoryGunEntities() {
    }

    /**
     * Deferred register of all Armory entity types; attached to the mod event bus by the mod constructor.
     */
    public static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE,
          MekanismArmory.MOD_ID);

    /**
     * The rifle projectile.
     *
     * <p>Category {@link MobCategory#MISC} keeps the entity out of every animal/monster spawn cycle, and the small tracking
     * range only keeps it streamed to players close to its flight path; it never forces a chunk to load.
     */
    public static final DeferredHolder<EntityType<?>, EntityType<GunProjectile>> PROJECTILE = ENTITIES.register("gun_projectile",
          () -> EntityType.Builder.<GunProjectile>of(GunProjectile::new, MobCategory.MISC)
                .sized(0.25F, 0.25F)
                .clientTrackingRange(8)
                .updateInterval(1)
                .build(MekanismArmory.id("gun_projectile").toString()));
}
