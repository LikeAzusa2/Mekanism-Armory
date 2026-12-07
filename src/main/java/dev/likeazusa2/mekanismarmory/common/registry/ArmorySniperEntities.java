package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.ElectromagneticProjectile;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;

public final class ArmorySniperEntities {
    public static final DeferredHolder<EntityType<?>, EntityType<ElectromagneticProjectile>> PROJECTILE =
          ArmoryGunEntities.ENTITIES.register("electromagnetic_projectile",
                () -> EntityType.Builder.<ElectromagneticProjectile>of(ElectromagneticProjectile::new, MobCategory.MISC)
                      .sized(0.125F, 0.125F).clientTrackingRange(16).updateInterval(1)
                      .build(MekanismArmory.id("electromagnetic_projectile").toString()));

    private ArmorySniperEntities() {
    }

    public static void register() {
    }
}
