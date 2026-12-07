package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Common-safe registration; attach once from the mod constructor before registry events. */
public final class ArmoryRifleEffects {
    public static final DeferredRegister<ParticleType<?>> PARTICLES = DeferredRegister.create(Registries.PARTICLE_TYPE, MekanismArmory.MOD_ID);
    public static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, MekanismArmory.MOD_ID);

    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> SPARK = particle("rifle_spark");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> FLASH = particle("rifle_flash");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> SMOKE = particle("rifle_smoke");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> DUST = particle("rifle_dust");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> ACID_DROP = particle("rifle_acid_drop");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> ACID_MIST = particle("rifle_acid_mist");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> ACID_BUBBLE = particle("rifle_acid_bubble");
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> ENERGY = particle("rifle_energy");

    public static final DeferredHolder<SoundEvent, SoundEvent> FIRE_LASER = sound("rifle.fire.laser");
    public static final DeferredHolder<SoundEvent, SoundEvent> FIRE_RADIATION = sound("rifle.fire.radiation");
    public static final DeferredHolder<SoundEvent, SoundEvent> FIRE_NORMAL = sound("rifle.fire.normal");
    public static final DeferredHolder<SoundEvent, SoundEvent> FIRE_ARMOR_PIERCING = sound("rifle.fire.armor_piercing");
    public static final DeferredHolder<SoundEvent, SoundEvent> FIRE_EXPLOSIVE = sound("rifle.fire.explosive");
    public static final DeferredHolder<SoundEvent, SoundEvent> IMPACT_STONE = sound("rifle.impact.stone");
    public static final DeferredHolder<SoundEvent, SoundEvent> IMPACT_METAL = sound("rifle.impact.metal");
    public static final DeferredHolder<SoundEvent, SoundEvent> IMPACT_WOOD = sound("rifle.impact.wood");
    public static final DeferredHolder<SoundEvent, SoundEvent> IMPACT_FLESH = sound("rifle.impact.flesh");
    public static final DeferredHolder<SoundEvent, SoundEvent> IMPACT_WATER = sound("rifle.impact.water");
    public static final DeferredHolder<SoundEvent, SoundEvent> IMPACT_SHIELD = sound("rifle.impact.shield");
    public static final DeferredHolder<SoundEvent, SoundEvent> ACID_START = sound("rifle.acid.start");
    public static final DeferredHolder<SoundEvent, SoundEvent> ACID_LOOP = sound("rifle.acid.loop");
    public static final DeferredHolder<SoundEvent, SoundEvent> ACID_STOP = sound("rifle.acid.stop");
    public static final DeferredHolder<SoundEvent, SoundEvent> BURN_START = sound("rifle.burn.start");
    public static final DeferredHolder<SoundEvent, SoundEvent> BURN_LOOP = sound("rifle.burn.loop");
    public static final DeferredHolder<SoundEvent, SoundEvent> BURN_STOP = sound("rifle.burn.stop");

    private ArmoryRifleEffects() {
    }

    public static void register(IEventBus bus) {
        PARTICLES.register(bus);
        SOUNDS.register(bus);
    }

    private static DeferredHolder<ParticleType<?>, SimpleParticleType> particle(String name) {
        return PARTICLES.register(name, () -> new SimpleParticleType(false));
    }

    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(MekanismArmory.id(name)));
    }
}
