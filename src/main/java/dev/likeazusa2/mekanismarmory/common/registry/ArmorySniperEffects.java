package dev.likeazusa2.mekanismarmory.common.registry;

import dev.likeazusa2.mekanismarmory.MekanismArmory;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ArmorySniperEffects {
    private static final DeferredRegister<SoundEvent> SOUNDS = DeferredRegister.create(Registries.SOUND_EVENT, MekanismArmory.MOD_ID);
    public static final DeferredHolder<SoundEvent, SoundEvent> CHARGE = sound("sniper.charge");
    public static final DeferredHolder<SoundEvent, SoundEvent> READY = sound("sniper.ready");
    public static final DeferredHolder<SoundEvent, SoundEvent> STARPIERCER = sound("sniper.fire.starpiercer");
    public static final DeferredHolder<SoundEvent, SoundEvent> NULLPOINT = sound("sniper.fire.nullpoint");
    public static final DeferredHolder<SoundEvent, SoundEvent> STONE = sound("sniper.impact.stone");
    public static final DeferredHolder<SoundEvent, SoundEvent> METAL = sound("sniper.impact.metal");
    public static final DeferredHolder<SoundEvent, SoundEvent> SOFT = sound("sniper.impact.soft");
    public static final DeferredHolder<SoundEvent, SoundEvent> PHASE = sound("sniper.impact.phase");
    public static final DeferredHolder<SoundEvent, SoundEvent> DEFLECT = sound("sniper.impact.deflect");
    private ArmorySniperEffects() { }
    public static void register(IEventBus bus) { SOUNDS.register(bus); }
    private static DeferredHolder<SoundEvent, SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(MekanismArmory.id(name)));
    }
}
