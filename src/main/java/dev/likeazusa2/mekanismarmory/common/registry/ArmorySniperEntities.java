package dev.likeazusa2.mekanismarmory.common.registry;

import com.mojang.serialization.Codec;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.entity.ElectromagneticProjectile;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

public final class ArmorySniperEntities {
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
          DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, MekanismArmory.MOD_ID);
    // The corpse may unload before tickDeath removes it. Do not copy this flag to a respawned player.
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Boolean>> NULLPOINT_DEATH =
          ATTACHMENTS.register("nullpoint_death", () -> AttachmentType.builder(() -> false).serialize(Codec.BOOL).build());

    public static final DeferredHolder<EntityType<?>, EntityType<ElectromagneticProjectile>> PROJECTILE =
          ArmoryGunEntities.ENTITIES.register("electromagnetic_projectile",
                () -> EntityType.Builder.<ElectromagneticProjectile>of(ElectromagneticProjectile::new, MobCategory.MISC)
                      .sized(0.125F, 0.125F).clientTrackingRange(16).updateInterval(1)
                      .build(MekanismArmory.id("electromagnetic_projectile").toString()));

    private ArmorySniperEntities() {
    }

    public static void register(IEventBus modBus) {
        ATTACHMENTS.register(modBus);
    }
}
